package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Verify that a constant feed does not hide changes in vessel specifications or outlet inventories.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SeparatorRepeatedRunTest {
  /**
   * Check the steady energy balance on a dry gas, including unit conversion and switching heat off again.
   *
   * @param threePhase whether to use a three-phase vessel
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void changedHeatDutyUpdatesOutlets(boolean threePhase) {
    SystemInterface fluid = new SystemSrkEos(300.0, 5.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    Separator vessel = threePhase ? new ThreePhaseSeparator("vessel", feed) : new Separator("vessel", feed);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(vessel);
    process.run();
    assertTrue(process.solved());
    assertEquals(1000.0, vessel.getGasOutStream().getFlowRate("kg/hr"), 1e-6);
    double inletEnthalpy = feed.getFluid().getEnthalpy();
    assertEquals(inletEnthalpy, vessel.getGasOutStream().getFluid().getEnthalpy(), 0.01);

    vessel.setHeatInput(10.0, "kW");
    process.run();
    assertTrue(process.solved());
    SystemInterface heated = vessel.getGasOutStream().getFluid();
    assertEquals(1000.0, heated.getFlowRate("kg/hr"), 1e-6);
    assertEquals(10000.0, heated.getEnthalpy() - inletEnthalpy, 0.01);
    assertTrue(heated.getTemperature() > feed.getTemperature());

    vessel.setHeatDuty(10000.0);
    process.run();
    assertSame(heated, vessel.getGasOutStream().getFluid(), "The equivalent duty permits reuse");
    vessel.setDuty(0.0);
    process.run();
    assertTrue(process.solved());
    assertEquals(inletEnthalpy, vessel.getGasOutStream().getFluid().getEnthalpy(), 0.01);
    assertEquals(feed.getTemperature(), vessel.getGasOutStream().getTemperature(), 1e-6);
  }

  /**
   * Create an equilibrated feed containing both gas and oil.
   *
   * @return solved feed at 260 K and 20 bara
   */
  private Stream twoPhaseFeed() {
    SystemInterface fluid = new SystemSrkEos(260.0, 20.0);
    fluid.addComponent("methane", 3.0);
    fluid.addComponent("n-butane", 2.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    assertTrue(feed.getFluid().hasPhaseType("gas"));
    assertTrue(feed.getFluid().hasPhaseType("oil"));
    return feed;
  }

  /** A feed-based carryover transfers the specified share of each oil component to the gas product. */
  @Test
  void changedEntrainmentRedistributesOil() {
    Stream feed = twoPhaseFeed();
    Separator vessel = new Separator("vessel", feed);
    vessel.run();
    double oil = feed.getFluid().getPhase("oil").getFlowRate("kg/hr");
    assertEquals(oil, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-6);

    vessel.setEntrainment(0.1, "mole", "feed", "oil", "gas");
    vessel.run();
    SystemInterface liquid = vessel.getLiquidOutStream().getFluid();
    assertEquals(0.9 * oil, liquid.getFlowRate("kg/hr"), 1e-6);
    assertEquals(1000.0 - 0.9 * oil, vessel.getGasOutStream().getFlowRate("kg/hr"), 1e-6);
    vessel.setEntrainment(0.1, "mole", "feed", "oil", "gas");
    vessel.run();
    assertSame(liquid, vessel.getLiquidOutStream().getFluid());
    vessel.setEntrainment(0.0, "mole", "feed", "oil", "gas");
    vessel.run();
    assertEquals(oil, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-6);
  }

  /**
   * A failed product entrainment calculation must still fail until its invalid basis is corrected.
   *
   * @param threePhase whether to use a three-phase vessel
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void failedRunIsNotReusable(boolean threePhase) {
    Stream feed = twoPhaseFeed();
    Separator vessel = threePhase ? new ThreePhaseSeparator("vessel", feed) : new Separator("vessel", feed);
    vessel.setEntrainment(0.1, "unsupported", "product", "oil", "gas");
    RuntimeException failure = assertThrows(RuntimeException.class, vessel::run);
    assertTrue(failure.getMessage().contains("unsupported"));
    RuntimeException retried = assertThrows(RuntimeException.class, vessel::run);
    assertEquals(failure.getMessage(), retried.getMessage());
    vessel.setEntrainment(0.0, "mole", "product", "oil", "gas");
    vessel.run();
    assertEquals(1000.0,
        vessel.getGasOutStream().getFlowRate("kg/hr") + vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-6);
  }

  /** Bypassing zeroes both products, so the previous split cannot serve a subsequent active run. */
  @Test
  void restoringMinimumFlowRestoresBothProducts() {
    Stream feed = twoPhaseFeed();
    Separator vessel = new Separator("vessel", feed);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(vessel);
    process.run();
    double oil = feed.getFluid().getPhase("oil").getFlowRate("kg/hr");
    double threshold = vessel.getMinimumFlow();
    vessel.setMinimumFlow(1100.0);
    process.run();
    assertFalse(vessel.isActive());
    assertEquals(0.0, vessel.getGasOutStream().getFlowRate("kg/hr"), 1e-8);
    assertEquals(0.0, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-8);

    vessel.setMinimumFlow(threshold);
    process.run();
    assertTrue(process.solved());
    assertTrue(vessel.isActive());
    assertEquals(oil, vessel.getLiquidOutStream().getFlowRate("kg/hr"), 1e-6);
    assertEquals(1000.0 - oil, vessel.getGasOutStream().getFlowRate("kg/hr"), 1e-6);
  }
}
