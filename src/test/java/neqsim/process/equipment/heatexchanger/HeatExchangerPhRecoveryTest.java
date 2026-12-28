package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import org.junit.jupiter.api.Test;

/**
 * A separated CPA glycol stream can fail the outlet PH flash from the capacity evaluation state.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HeatExchangerPhRecoveryTest {
  /**
   * Construct the observed stream without changing the feed history of the drum.
   *
   * @param name stream name
   * @param temperature temperature in kelvin
   * @param pressure pressure in bars absolute
   * @param methane methane rate in mol/s
   * @param water water rate in mol/s
   * @param teg TEG rate in mol/s
   * @return equilibrated feed
   */
  private Stream feed(String name, double temperature, double pressure, double methane, double water, double teg) {
    var f = new SystemSrkCPAstatoil(temperature, pressure);
    f.addComponent("methane", methane);
    f.addComponent("water", water);
    f.addComponent("TEG", teg);
    f.setMixingRule(10);
    f.setMultiPhaseCheck(true);
    var s = new Stream(name, f);
    s.run();
    return s;
  }

  /** Reproduce the failed PH iteration and confirm both outlet enthalpies against a separate reference. */
  @Test
  void separatedRichGlycolKeepsDutyAndPressure() {
    Stream inlet = feed("Rich feed", 311.32935786569004, 4.8, 0.27032107202275113, 1.9111865590336319,
        10.59614198844169);
    Separator drum = new Separator("Flash drum", inlet);
    drum.run();
    var cold = drum.getLiquidOutStream();
    Stream hot = feed("Lean glycol", 400.3379022662589, 1.25, 0, 0.3277245135200326, 10.596425937147721);
    double before = cold.getTemperature();
    HeatExchanger hx = new HeatExchanger("HEX 1", cold, hot);
    hx.setThermalEffectiveness(.40);
    hx.setGuessOutTemperature(365.15);
    hx.run();
    var outlet = hx.getOutStream(0);
    double heating = outlet.getFluid().getEnthalpy() - cold.getFluid().getEnthalpy();
    double cooling = hot.getFluid().getEnthalpy() - hx.getOutStream(1).getFluid().getEnthalpy();
    assertEquals(before, cold.getTemperature(), 1e-8);
    assertTrue(outlet.getFluid().doMultiPhaseCheck());
    assertEquals(cold.getPressure(), outlet.getPressure(), 1e-10);
    assertEquals(heating, cooling, .01);
    assertEquals(heating, Math.abs(hx.getDuty()), .01);
    // A fresh single liquid feed with the same component rates gives these outlet values.
    assertEquals(137254.774, heating, .1);
    assertEquals(347.090483, outlet.getTemperature(), 1e-4);
    assertEquals(1, outlet.getFluid().getNumberOfPhases());
    assertEquals(cold.getFlowRate("kg/hr"), outlet.getFlowRate("kg/hr"), 1e-7);
  }
}
