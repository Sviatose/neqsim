package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Compare recycle-like feed changes against independently initialized TEG stills. */
class TegFeedPerturbationTest {
  private static final double PRESSURE = 1.21325;

  private static class Still {
    final DistillationColumn column = new DistillationColumn("still", 1, true, true);
    final Stream glycol;
    final Stream gas;

    Still(double water, double stripRate) {
      SystemInterface fluid = new SystemSrkCPAstatoil(418.15, PRESSURE);
      fluid.addComponent("nitrogen", 0.00005);
      fluid.addComponent("water", water);
      fluid.addComponent("TEG", 0.99995 - water);
      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
      glycol = new Stream("rich glycol", fluid);
      SystemInterface strip = fluid.clone();
      strip.setMolarComposition(new double[] {1.0, 0.0, 0.0});
      gas = new Stream("stripping gas", strip);
      gas.setTemperature(199.0, "C");
      update(water, stripRate);
      column.addFeedStream(glycol, 1);
      column.getTray(1).addStream(gas);
      column.getReboiler().setOutletTemperature(482.15);
      column.getCondenser().setOutletTemperature(364.15);
      column.setTopPressure(PRESSURE - 0.02);
      column.setBottomPressure(PRESSURE);
    }

    void update(double water, double stripRate) {
      glycol.getFluid().setMolarComposition(new double[] {0.00005, water, 0.99995 - water});
      glycol.setFlowRate(400.0, "kg/hr");
      glycol.run();
      gas.setFlowRate(stripRate, "kg/hr");
      gas.run();
    }

    void solveAndCheck() {
      column.run();
      assertTrue(column.solved(), column::getConvergenceDiagnostics);
      assertEquals(DistillationColumn.SolveStatus.RIGOROUS_CONVERGED, column.getLastSolveStatus());
      assertFalse(column.wasFeedFlashFallbackApplied());
      double hIn = glycol.getFluid().getEnthalpy() + gas.getFluid().getEnthalpy();
      double hOut = column.getGasOutStream().getFluid().getEnthalpy()
          + column.getLiquidOutStream().getFluid().getEnthalpy();
      assertEquals(hOut - hIn, column.getReboiler().getDuty() + column.getCondenser().getDuty(), 0.02 * Math.abs(hIn),
          "signed external energy balance (W)");
      for (int i = 0; i < 3; i++) {
        double input = componentFlow(glycol, i) + componentFlow(gas, i);
        assertEquals(input, componentFlow(column.getGasOutStream(), i) + componentFlow(column.getLiquidOutStream(), i),
            0.002 * input, "external component balance (mol/hr), index " + i);
      }
    }
  }

  private static double componentFlow(StreamInterface stream, int index) {
    return stream.getFlowRate("mol/hr") * stream.getFluid().getMolarComposition()[index];
  }

  private void checkChangedFeed(double water, double gasRate) {
    Still warm = new Still(0.19995, 13.0);
    warm.solveAndCheck();
    warm.update(water, gasRate);
    warm.solveAndCheck();
    Still fresh = new Still(water, gasRate);
    fresh.solveAndCheck();
    assertEquals(fresh.column.getLiquidOutStream().getFluid().getMolarComposition()[1],
        warm.column.getLiquidOutStream().getFluid().getMolarComposition()[1], 2.0e-4,
        "lean glycol water mole fraction");
    assertEquals(componentFlow(fresh.column.getGasOutStream(), 1), componentFlow(warm.column.getGasOutStream(), 1), 1.0,
        "water removal (mol/hr)");
    assertEquals(fresh.column.getReboiler().getDuty(), warm.column.getReboiler().getDuty(), 100.0, "reboiler W");
    assertEquals(fresh.column.getCondenser().getDuty(), warm.column.getCondenser().getDuty(), 100.0, "condenser W");
  }

  /** Compare a numerical tray guess with an independent cold solve using identical specified feeds. */
  @Test
  void freeTrayGuessKeepsRegeneratorSpecifications() {
    Still reference = new Still(0.19995, 13.0);
    reference.column.setTemperatureTolerance(1e-6);
    reference.solveAndCheck();
    Still seeded = new Still(0.19995, 13.0);
    seeded.column.setTemperatureTolerance(1e-6);
    String key = DistillationColumn.trayTemperatureVariable(1);
    double kelvin = reference.column.getTray(1).getTemperature() + 1;
    try (var start = seeded.column.applyInitialGuess(java.util.Map.of(key, kelvin))) {
      assertTrue(start != neqsim.process.equipment.InitializableEquipment.Start.SKIPPED);
      seeded.solveAndCheck();
    }
    assertTrue(seeded.column.getInitializationVariables().isEmpty());
    assertEquals(482.15, seeded.column.getReboiler().getOutTemperature());
    assertEquals(364.15, seeded.column.getCondenser().getOutTemperature());
    assertEquals(13, seeded.gas.getFlowRate("kg/hr"), 1e-8);
    assertEquals(400, seeded.glycol.getFlowRate("kg/hr"), 1e-8);
    assertEquals(reference.column.getTray(1).getTemperature(), seeded.column.getTray(1).getTemperature(), 1e-4);
    assertEquals(reference.column.getReboiler().getDuty(), seeded.column.getReboiler().getDuty(), 0.1);
    assertEquals(reference.column.getCondenser().getDuty(), seeded.column.getCondenser().getDuty(), 0.1);
  }

  @Test
  void richerWaterFeedMatchesFreshSolution() {
    checkChangedFeed(0.21995, 13.0);
  }

  @Test
  void increasedStrippingGasMatchesFreshSolution() {
    checkChangedFeed(0.19995, 15.0);
  }
}
