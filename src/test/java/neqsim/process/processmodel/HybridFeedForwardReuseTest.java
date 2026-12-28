package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.graph.ProcessGraph;
import neqsim.process.processmodel.graph.ProcessNode;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Verify reuse ahead of a real recycle loop in both parallel and single-unit execution levels.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HybridFeedForwardReuseTest {
  /** Two trains feed a mixer with an 80 percent product and 20 percent recycle split. */
  private static final class Plant {
    private final ProcessSystem process = new ProcessSystem();
    private final Stream variable;
    private final Stream fixed;
    private final Heater first;
    private final Heater second;
    private final Cooler cooler;
    private final Splitter splitter;
    private final Recycle recycle;

    /**
     * Build two independent heating trains, one with an additional cooling step.
     *
     * @param rate variable feed flow in kg/h
     */
    private Plant(double rate) {
      SystemInterface gas = new SystemSrkEos(300.0, 10.0);
      gas.addComponent("methane", 1.0);
      gas.setMixingRule("classic");
      variable = new Stream("variable", gas.clone());
      variable.setFlowRate(rate, "kg/hr");
      fixed = new Stream("fixed", gas.clone());
      fixed.setFlowRate(2000.0, "kg/hr");
      first = new Heater("variable heater", variable);
      first.setOutletTemperature(310.0, "K");
      second = new Heater("fixed heater", fixed);
      second.setOutletTemperature(330.0, "K");
      cooler = new Cooler("fixed cooler", second.getOutletStream());
      cooler.setOutletTemperature(310.0, "K");

      Stream returned = new Stream("return", gas);
      returned.setFlowRate(100.0, "kg/hr");
      Mixer mixer = new Mixer("mixer");
      mixer.addStream(first.getOutletStream());
      mixer.addStream(cooler.getOutletStream());
      mixer.addStream(returned);
      splitter = new Splitter("splitter", mixer.getOutletStream(), 2);
      splitter.setSplitFactors(new double[] {0.8, 0.2});
      recycle = new Recycle("recycle");
      recycle.addStream(splitter.getSplitStream(1));
      recycle.setOutletStream(returned);
      recycle.setTolerance(1e-7);

      process.add(variable);
      process.add(fixed);
      process.add(first);
      process.add(second);
      process.add(cooler);
      process.add(mixer);
      process.add(splitter);
      process.add(recycle);
      process.setProfilingEnabled(true);
    }

    /** Check that the two heaters and the single cooler precede all nodes in the loop. */
    private void checkLevels() {
      ProcessGraph graph = process.buildGraph();
      ProcessGraph.ParallelPartition plan = graph.partitionForParallelExecution();
      Map<ProcessNode, Integer> levels = plan.getNodeToLevel();
      int parallel = levels.get(graph.getNode(first));
      int single = levels.get(graph.getNode(cooler));
      assertEquals(parallel, levels.get(graph.getNode(second)).intValue());
      assertEquals(1, plan.getLevels().get(single).size());
      assertTrue(graph.getNodesInRecycleLoops().contains(graph.getNode(recycle)));
      for (ProcessNode node : graph.getNodesInRecycleLoops()) {
        assertTrue(levels.get(node) > single);
      }
    }

    /**
     * Check both upstream trains and the analytically known total and recirculated mass rates.
     *
     * @param rate variable feed flow in kg/h
     */
    private void checkSolution(double rate) {
      assertTrue(process.solved());
      assertTrue(recycle.isActive());
      assertTrue(recycle.solved());
      assertEquals(rate, first.getOutletStream().getFlowRate("kg/hr"), 1e-6);
      assertEquals(310.0, first.getOutletStream().getTemperature(), 1e-6);
      assertEquals(2000.0, second.getOutletStream().getFlowRate("kg/hr"), 1e-6);
      assertEquals(330.0, second.getOutletStream().getTemperature(), 1e-6);
      assertEquals(2000.0, cooler.getOutletStream().getFlowRate("kg/hr"), 1e-6);
      assertEquals(310.0, cooler.getOutletStream().getTemperature(), 1e-6);
      assertEquals(rate + 2000.0, splitter.getSplitStream(0).getFlowRate("kg/hr"), 0.01);
      assertEquals((rate + 2000.0) / 4.0, splitter.getSplitStream(1).getFlowRate("kg/hr"), 0.01);
    }
  }

  /** A changed branch and loop must still solve, while the unchanged branch avoids both equipment calls. */
  @Test
  void changingOneFeedReusesOnlyTheIndependentTrain() {
    Plant warm = new Plant(1000.0);
    warm.checkLevels();
    warm.process.run();
    warm.checkSolution(1000.0);
    Map<String, double[]> initial = warm.process.getExecutionProfile();
    assertEquals(1.0, initial.get("variable heater")[1]);
    assertEquals(1.0, initial.get("fixed heater")[1]);
    assertEquals(1.0, initial.get("fixed cooler")[1]);
    assertTrue(initial.get("recycle")[1] > 1.0);

    warm.variable.setFlowRate(1500.0, "kg/hr");
    UUID id = UUID.randomUUID();
    warm.process.run(id);
    warm.checkSolution(1500.0);
    assertEquals(id, warm.process.getCalculationIdentifier());
    assertEquals(id, warm.first.getCalculationIdentifier());
    assertEquals(id, warm.second.getCalculationIdentifier());
    assertEquals(id, warm.cooler.getCalculationIdentifier());

    Plant fresh = new Plant(1500.0);
    fresh.process.run();
    fresh.checkSolution(1500.0);
    assertEquals(fresh.first.getDuty(), warm.first.getDuty(), 0.01);
    assertEquals(fresh.second.getDuty(), warm.second.getDuty(), 0.01);
    assertEquals(fresh.cooler.getDuty(), warm.cooler.getDuty(), 0.01);
    assertEquals(fresh.splitter.getSplitStream(0).getTemperature(), warm.splitter.getSplitStream(0).getTemperature(),
        1e-4);
    Map<String, double[]> repeated = warm.process.getExecutionProfile();
    assertEquals(1.0, repeated.get("variable heater")[1]);
    assertTrue(repeated.get("recycle")[1] > 0.0);
    assertAll(() -> assertFalse(repeated.containsKey("fixed heater"), "Unchanged parallel heater ran"),
        () -> assertFalse(repeated.containsKey("fixed cooler"), "Unchanged single-unit cooler ran"));
  }

  /** A threshold change is pending even when the upstream temperatures and flows still match. */
  @Test
  void changingMinimumFlowBypassesAndRestoresCooler() {
    Plant plant = new Plant(1000.0);
    plant.process.run();
    plant.checkSolution(1000.0);
    double minimum = plant.cooler.getMinimumFlow();
    plant.cooler.setMinimumFlow(2200.0);
    plant.process.run();
    assertTrue(plant.process.solved());
    assertFalse(plant.cooler.isActive());
    assertEquals(330.0, plant.cooler.getOutletStream().getTemperature(), 1e-6);
    assertEquals(2000.0, plant.cooler.getOutletStream().getFlowRate("kg/hr"), 1e-6);
    assertEquals(1.0, plant.process.getExecutionProfile().get("fixed cooler")[1]);

    plant.cooler.setMinimumFlow(minimum);
    plant.process.run();
    assertTrue(plant.cooler.isActive());
    plant.checkSolution(1000.0);
    assertEquals(1.0, plant.process.getExecutionProfile().get("fixed cooler")[1]);
  }

  /** The changed heater and its dependent cooler must both run even when both feeds are unchanged. */
  @Test
  void changingHeaterTargetPropagatesToCooler() {
    Plant plant = new Plant(1000.0);
    plant.process.run();
    plant.checkSolution(1000.0);
    double previousDuty = plant.cooler.getDuty();
    plant.second.setOutletTemperature(340.0, "K");
    plant.process.run();
    assertTrue(plant.process.solved());
    assertTrue(plant.recycle.solved());
    assertEquals(340.0, plant.second.getOutletStream().getTemperature(), 1e-6);
    assertEquals(310.0, plant.cooler.getOutletStream().getTemperature(), 1e-6);
    assertTrue(plant.cooler.getDuty() < previousDuty);
    assertEquals(plant.cooler.getOutletStream().getFluid().getEnthalpy()
        - plant.second.getOutletStream().getFluid().getEnthalpy(), plant.cooler.getDuty(), 0.01);
    Map<String, double[]> repeated = plant.process.getExecutionProfile();
    assertEquals(1.0, repeated.get("fixed heater")[1]);
    assertEquals(1.0, repeated.get("fixed cooler")[1]);
  }

  /** Hybrid execution must still propagate a deliberate change smaller than the scalar reuse tolerance. */
  @Test
  void smallRateChangeReachesHeaterDischarge() {
    Plant plant = new Plant(1000.0);
    plant.process.run();
    plant.checkSolution(1000.0);
    double rate = 1000.0005;
    plant.variable.setFlowRate(rate, "kg/hr");
    plant.process.run();
    assertEquals(rate, plant.variable.getFlowRate("kg/hr"), 1e-9);
    assertEquals(rate, plant.first.getOutletStream().getFlowRate("kg/hr"), 1e-9);
    plant.checkSolution(rate);
    assertEquals(1.0, plant.process.getExecutionProfile().get("variable heater")[1]);
  }
}
