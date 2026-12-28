package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * A small change in a circulating gas must propagate even at nearly constant enthalpy.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SeparatorCompositionCacheTest {
  /**
   * A small gas composition change leaves all three scalar cache keys within tolerance.
   *
   * @param threePhase whether to exercise the three-phase implementation
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void refreshesGasAtConstantFlow(boolean threePhase) {
    SystemSrkEos fluid = new SystemSrkEos(330.0, 3.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule(2);
    Stream feed = new Stream("Gas", fluid);
    feed.setFlowRate(100, "kg/hr");
    feed.run();
    Separator separator = threePhase ? new ThreePhaseSeparator("Three", feed) : new Separator("Two", feed);
    separator.run();
    double oldEnthalpy = feed.getFluid().getEnthalpy();
    double target = 0.90000001;
    feed.getFluid().setMolarComposition(new double[] {target, 1.0 - target});
    feed.setFlowRate(100, "kg/hr");
    feed.run();
    assertTrue(Math.abs(1.0 - oldEnthalpy / feed.getFluid().getEnthalpy()) < 1e-6);
    separator.run();
    assertEquals(target, separator.getGasOutStream().getFluid().getComponent("methane").getz(), 1e-12);
  }
}
