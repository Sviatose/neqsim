package neqsim.process.processmodel;

import static neqsim.process.equipment.InitializableEquipment.ISENTROPIC_TEMPERATURE;
import static neqsim.process.equipment.InitializableEquipment.OUTLET_TEMPERATURE;
import static neqsim.process.equipment.heatexchanger.HeatExchanger.SIDE_0_TEMPERATURE;
import static neqsim.process.equipment.heatexchanger.HeatExchanger.SIDE_1_TEMPERATURE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import neqsim.process.equipment.FlashTemperatureStart;
import neqsim.process.equipment.InitializableEquipment;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;

/**
 * Numerical starts must respect independent variables through changes in operating mode.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class EquipmentInitializationTest {
  private static final double GUESS = 303.1234567;
  private static final Map<String, Double> HINT = Map.of(OUTLET_TEMPERATURE, GUESS);

  /**
   * Observe a unique numerical hint even on the cloned fluid used by a flash.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class ObservedFluid extends SystemSrkEos {
    private static final long serialVersionUID = 1L;
    private final transient AtomicInteger hits = new AtomicInteger();

    /** {@inheritDoc} */
    @Override
    public void setTemperature(double temperature) {
      super.setTemperature(temperature);
      if (hits != null && temperature == GUESS) {
        hits.incrementAndGet();
      }
    }
  }

  /**
   * Prepare a one-phase stream for an independent steady-state run.
   *
   * @param name stream name
   * @param fluid empty test system
   * @param component fluid component
   * @param kelvin inlet temperature
   * @return flashed inlet
   */
  private static Stream feed(String name, SystemSrkEos fluid, String component, double kelvin) {
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule(2);
    var s = new Stream(name, fluid);
    s.setTemperature(kelvin, "K");
    s.setPressure(5.0, "bara");
    s.setFlowRate(3500.0, "kg/hr");
    s.run();
    return s;
  }

  /** A temperature specification, temperature increment and a specified outlet all block PH guesses. */
  @Test
  void heaterUsesCurrentMode() {
    var heater = new Heater("heater");
    assertTrue(heater.getInitializationVariables().isEmpty());
    heater.setDuty(7000);
    assertEquals(HINT.keySet(), heater.getInitializationVariables());
    heater.setOutletTemperature(42, "C");
    assertTrue(heater.getInitializationVariables().isEmpty());
    assertSame(InitializableEquipment.Start.SKIPPED, heater.applyInitialGuess(HINT));
    assertEquals(42, heater.getSpecifiedOutletTemperature());
    heater.setdT(5);
    assertTrue(heater.getInitializationVariables().isEmpty());
    heater.setEnergyStream(new EnergyStream("external duty"));
    assertEquals(HINT.keySet(), heater.getInitializationVariables());
    heater.setSpecification("out stream");
    assertTrue(heater.getInitializationVariables().isEmpty());
    var cooler = new Cooler("cooler");
    cooler.setDuty(-1000);
    assertEquals(HINT.keySet(), cooler.getInitializationVariables());
    cooler.setOutletTemperature(293.15);
    assertTrue(cooler.getInitializationVariables().isEmpty());
  }

  /** A queued proposal is copied, consumed once and cannot change feed or heater specifications. */
  @Test
  void numericalOnlyAndConsumedOnce() {
    var source = new ObservedFluid();
    var gas = feed("feed", source, "n-decane", 300.0);
    var heater = new Heater("heater", gas);
    heater.setDuty(7000);
    var p = new ProcessSystem();
    p.add(gas);
    p.add(heater);
    assertEquals(Map.of("heater", HINT.keySet()), p.getInitializationVariables());
    var mutable = new HashMap<>(HINT);
    p.initialize(Map.of("heater", mutable, "feed", HINT));
    mutable.clear();
    assertEquals(0, source.hits.get());
    p.run();
    assertTrue(p.solved());
    assertTrue(source.hits.get() > 0);
    assertEquals(300.0, gas.getTemperature(), 1e-9);
    assertEquals(3500.0, gas.getFlowRate("kg/hr"), 1e-8);
    assertEquals(7000, heater.getDuty(), 1e-3);
    var reference = new Heater("ordinary", gas);
    reference.setDuty(7000);
    reference.run();
    assertEquals(reference.getOutletStream().getTemperature(), heater.getOutletStream().getTemperature(), 1e-6);
    int consumed = source.hits.get();
    heater.setDuty(8200);
    p.run();
    assertEquals(consumed, source.hits.get());
    assertEquals(8200, heater.getDuty(), 1e-3);
    assertEquals(HINT.keySet(), heater.getInitializationVariables());
  }

  /** Re-read the mode at execution, even when the proposal was valid when queued. */
  @Test
  void setpointChangedAfterPrediction() {
    var fluid = new ObservedFluid();
    var gas = feed("feed", fluid, "methane", 300.0);
    var heater = new Heater("heater", gas);
    var p = new ProcessSystem();
    p.add(gas);
    p.add(heater);
    heater.setDuty(7000);
    p.initialize(Map.of("heater", HINT));
    heater.setOutletTemperature(308.0);
    p.run();
    assertEquals(308.0, heater.getOutletStream().getTemperature(), 1e-9);
    assertEquals(0, fluid.hits.get());
    heater.setDuty(5000);
    p.run();
    assertEquals(0, fluid.hits.get());
    p.initialize(Map.of("heater", HINT));
    var manual = new FlashTemperatureStart(302.0, false);
    heater.initializeDutyFlash(manual);
    heater.setDuty(6000);
    p.run();
    assertEquals(1, manual.accepted());
    assertEquals(0, fluid.hits.get());
  }

  /** Invalid hints, cancelled requests and renamed replacements leave no latent temperature. */
  @Test
  void invalidOrReplacedUnit() {
    var fluid = new ObservedFluid();
    var gas = feed("feed", fluid, "methane", 300.0);
    var h = new Heater("heater", gas);
    h.setDuty(6000);
    var p = new ProcessSystem();
    p.add(gas);
    p.add(h);
    for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, 0, -1}) {
      assertSame(InitializableEquipment.Start.SKIPPED, h.applyInitialGuess(Map.of(OUTLET_TEMPERATURE, invalid)));
    }
    assertSame(InitializableEquipment.Start.SKIPPED, h.applyInitialGuess(Map.of("feedFlow", 123.0)));
    p.initialize(Map.of("heater", HINT));
    p.initialize(Map.of());
    p.run();
    assertEquals(0, fluid.hits.get());
    p.initialize(Map.of("heater", HINT));
    var other = new Heater("heater", gas);
    other.setDuty(8000);
    assertTrue(p.replaceUnit("heater", other));
    p.run();
    assertEquals(0, fluid.hits.get());
    assertEquals(8000.0, other.getDuty(), 1e-3);
  }

  /** Pump and compressor eligibility follows the active thermodynamic path. */
  @Test
  void pressureEquipmentModes() {
    var liquid = feed("liquid", new SystemSrkEos(), "n-decane", 300);
    var pump = new Pump("pump", liquid);
    pump.setOutletPressure(20.0);
    pump.setIsentropicEfficiency(.75);
    assertEquals(Set.of(ISENTROPIC_TEMPERATURE, OUTLET_TEMPERATURE), pump.getInitializationVariables());
    assertSame(InitializableEquipment.Start.SKIPPED, pump.applyInitialGuess(HINT));
    pump.setCalculateAsCompressor(false);
    assertTrue(pump.getInitializationVariables().isEmpty());
    pump.setCalculateAsCompressor(true);
    pump.setOutletTemperature(310.0);
    assertTrue(pump.getInitializationVariables().isEmpty());
    var fluid = new ObservedFluid();
    var gas = feed("gas", fluid, "methane", 300);
    var compressor = new Compressor("compressor", gas);
    compressor.setOutletPressure(5.2);
    compressor.setIsentropicEfficiency(.8);
    assertEquals(HINT.keySet(), compressor.getInitializationVariables());
    var ordinary = new Compressor("reference", gas);
    ordinary.setOutletPressure(5.2);
    ordinary.setIsentropicEfficiency(.8);
    ordinary.run();
    try (var start = compressor.applyInitialGuess(HINT)) {
      compressor.run();
      assertNotSame(InitializableEquipment.Start.SKIPPED, start);
    }
    assertTrue(fluid.hits.get() > 0);
    assertEquals(ordinary.getPower(), compressor.getPower(), 1e-3);
    assertEquals(ordinary.getOutletStream().getTemperature(), compressor.getOutletStream().getTemperature(), 1e-6);
    compressor.setUsePolytropicCalc(true);
    assertTrue(compressor.getInitializationVariables().isEmpty());
    compressor.setUsePolytropicCalc(false);
    compressor.setOutletTemperature(315.0);
    assertTrue(compressor.getInitializationVariables().isEmpty());
  }

  /** Discard unused guesses even if the dispatcher throws before the heater runs. */
  @Test
  void exceptionalRunDiscardsGuesses() {
    var gas = feed("gas", new SystemSrkEos(), "methane", 300.0);
    var h = new Heater("heater", gas);
    h.setDuty(7000);
    var p = new ProcessSystem() {
      private static final long serialVersionUID = 1L;

      /** {@inheritDoc} */
      @Override
      public void runOptimized(java.util.UUID id) {
        assertTrue(h.getInitializationVariables().isEmpty());
        throw new IllegalStateException("test interruption");
      }
    };
    p.setUseOptimizedExecution(true);
    p.add(gas);
    p.add(h);
    p.initialize(Map.of("heater", HINT));
    assertThrows(IllegalStateException.class, p::run);
    assertEquals(HINT.keySet(), h.getInitializationVariables());
    p.setUseOptimizedExecution(false);
    p.run();
    assertTrue(p.solved());
  }

  /** Check coupled heater and pump starts against the same train started normally. */
  @Test
  void trainKeepsDutyAndPressure() {
    double[] reference = null;
    for (boolean initialized : new boolean[] {false, true}) {
      var fluid = new ObservedFluid();
      var liquid = feed("liquid", fluid, "n-decane", 300.0);
      var h = new Heater("heater", liquid);
      h.setDuty(7000);
      var pump = new Pump("pump", h.getOutletStream());
      pump.setOutletPressure(20.0);
      pump.setIsentropicEfficiency(.75);
      var p = new ProcessSystem();
      p.add(liquid);
      p.add(h);
      p.add(pump);
      if (initialized) {
        p.initialize(Map.of("heater", HINT, "pump", Map.of(ISENTROPIC_TEMPERATURE, GUESS, OUTLET_TEMPERATURE, GUESS)));
      }
      p.run();
      assertTrue(p.solved());
      assertTrue(initialized ? fluid.hits.get() >= 3 : fluid.hits.get() == 0);
      assertEquals(7000, h.getDuty(), 1e-3);
      assertEquals(20, pump.getOutletStream().getPressure(), 1e-8);
      assertEquals(.75, pump.getIsentropicEfficiency(), 1e-12);
      if (reference == null) {
        reference = new double[] {pump.getOutletStream().getTemperature(), pump.getPower()};
      } else {
        assertEquals(reference[0], pump.getOutletStream().getTemperature(), 1e-6);
        assertEquals(reference[1], pump.getPower(), 1e-3);
      }
    }
  }

  /** Two-sided starts must never be confused with a duty-controlled single-stream heater. */
  @Test
  void exchangerSpecification() {
    var cold = feed("cold", new SystemSrkEos(), "methane", 290);
    var hot = feed("hot", new SystemSrkEos(), "methane", 370);
    var hx = new HeatExchanger("hx", cold, hot);
    hx.setThermalEffectiveness(.5);
    assertEquals(Set.of(SIDE_0_TEMPERATURE, SIDE_1_TEMPERATURE), hx.getInitializationVariables());
    hx.setDeltaT(10);
    assertTrue(hx.getInitializationVariables().isEmpty());
    hx.setUseDeltaT(false);
    hx.setSpecification("out stream");
    assertTrue(hx.getInitializationVariables().isEmpty());
    hx.setSpecification("outTemperature");
    assertTrue(hx.getInitializationVariables().isEmpty());
  }

  /** Free trays exclude specified outlets, manual guesses and terminal equipment. */
  @Test
  void columnLeavesFixedTraysAlone() {
    var column = new DistillationColumn("column", 3, true, true);
    column.getReboiler().setOutletTemperature(430);
    column.getCondenser().setOutletTemperature(315);
    column.getTray(1).setOutletTemperature(390);
    column.getTray(2).setTemperature(370);
    String free = DistillationColumn.trayTemperatureVariable(3);
    assertEquals(Set.of(free), column.getInitializationVariables());
    try (var start = column.applyInitialGuess(Map.of(free, 350.0))) {
      assertNotSame(InitializableEquipment.Start.SKIPPED, start);
      assertEquals(390, column.getTray(1).getOutTemperature());
      assertEquals(370, column.getTray(2).getTemperature());
      assertEquals(430, column.getReboiler().getOutTemperature());
      assertEquals(315, column.getCondenser().getOutTemperature());
    }
    assertEquals(Set.of(free), column.getInitializationVariables());
  }
}
