package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Calculator;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Round-trip operating specifications needed by heat-integrated regeneration.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ProcessDefinitionRoundTripTest {
  /** Check the definition before any outlet can have the correct calculated value. */
  @Test
  void preservesControlsAndFeedbackBeforeRun() {
    SystemSrkEos fluid = new SystemSrkEos(310.0, 4.0);
    fluid.addComponent("methane", 0.15);
    fluid.addComponent("water", 0.85);
    fluid.setMixingRule(2);
    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(100, "kg/hr");
    Stream second = feed.clone("Second");
    DistillationColumn column = new DistillationColumn("Still", 1, true, true);
    Heater preheat = new Heater("Preheat", feed);
    preheat.setEnergyStream(column.getCondenser().getEnergyStream());
    HeatExchanger hx = new HeatExchanger("HX", preheat.getOutletStream());
    hx.setFeedStream(1, second);
    hx.setThermalEffectiveness(0.4);
    column.addFeedStream(hx.getOutStream(0), 1);
    Heater heater = new Heater("Fixed T", hx.getOutStream(1));
    heater.setOutletTemperature(115.0, "C");
    Heater duty = new Heater("Fixed Q", heater.getOutletStream());
    duty.setEnergyInput(2800.0);
    Pump pump = new Pump("Pump", duty.getOutletStream());
    pump.setOutletPressure(50.0);
    Calculator calc = new Calculator("TEG makeup calculator");
    calc.addInputVariable(hx.getOutStream(1));
    calc.setOutputVariable(second);

    ProcessSystem p = new ProcessSystem();
    p.add(feed);
    p.add(second);
    p.add(preheat);
    p.add(hx);
    p.add(column);
    p.add(heater);
    p.add(duty);
    p.add(pump);
    p.add(calc);
    SimulationResult loaded = ProcessSystem.fromJson(p.toJson());
    assertTrue(loaded.isSuccess());
    assertTrue(loaded.getWarnings().isEmpty(), loaded.getWarnings().toString());
    ProcessSystem r = loaded.getProcessSystem();
    Heater warm = (Heater) r.getUnit("Preheat");
    assertFalse(warm.hasOutletTemperatureSpecification());
    assertSame(((DistillationColumn) r.getUnit("Still")).getCondenser().getEnergyStream(), warm.getEnergyStream());
    HeatExchanger result = (HeatExchanger) r.getUnit("HX");
    assertEquals(0.4, result.getSpecifiedEffectiveness(), 1e-12);
    assertEquals(50, ((Pump) r.getUnit("Pump")).getPressureSetpointBara(), 1e-9);
    Heater fixed = (Heater) r.getUnit("Fixed T");
    assertEquals(115, fixed.getSpecifiedOutletTemperature(), 1e-9);
    assertEquals("C", fixed.getSpecifiedOutletTemperatureUnit());
    Heater q = (Heater) r.getUnit("Fixed Q");
    assertTrue(q.hasDutySpecification());
    assertFalse(q.hasOutletTemperatureSpecification());
    assertEquals(2800.0, q.getEnergyInput(), 1e-9);
    Calculator makeup = (Calculator) r.getUnit("TEG makeup calculator");
    assertSame(result.getOutStream(1), makeup.getInputVariable().get(0));
    assertSame(r.getUnit("Second"), makeup.getOutputVariable());
  }
}
