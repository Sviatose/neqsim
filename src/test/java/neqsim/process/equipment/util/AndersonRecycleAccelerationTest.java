package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Flowsheet-level regression tests for automatically selected Anderson coordinates.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AndersonRecycleAccelerationTest {
  /**
   * Build a feed or tear without relying on a particular process chemical slate.
   *
   * @param name stream name
   * @param flow mass rate in kg/h
   * @param fraction methane mole fraction
   * @param ternary true for PR with nitrogen, false for binary SRK
   * @return flashed stream
   */
  private static Stream stream(String name, double flow, double fraction, boolean ternary) {
    SystemInterface fluid = ternary ? new SystemPrEos(305, 12) : new SystemSrkEos(305, 12);
    fluid.addComponent("methane", fraction);
    fluid.addComponent("ethane", 1 - fraction - (ternary ? 0.1 : 0));
    if (ternary) {
      fluid.addComponent("nitrogen", 0.1);
    }
    fluid.setMixingRule(2);
    Stream s = new Stream(name, fluid);
    s.setFlowRate(flow, "kg/hr");
    s.run();
    return s;
  }

  /**
   * Add an arbitrary closed block with one or two returns.
   *
   * @param process containing flowsheet
   * @param suffix unique identifier
   * @param ternary choice of fluid
   * @param two true for coupled returns
   * @return first return
   */
  private static Recycle loop(ProcessSystem process, String suffix, boolean ternary, boolean two) {
    Stream fresh = stream("s" + suffix, 100, 0.7, ternary);
    Stream tear = stream("t" + suffix, 45, 0.4, ternary);
    Mixer mixer = new Mixer("mix" + suffix);
    mixer.addStream(fresh);
    mixer.addStream(tear);
    process.add(fresh);
    process.add(tear);
    Stream other = null;
    if (two) {
      other = stream("other" + suffix, 5, 0.5, ternary);
      mixer.addStream(other);
      process.add(other);
    }
    Splitter split = new Splitter("split" + suffix, mixer.getOutletStream(), two ? 3 : 2);
    split.setSplitFactors(two ? new double[] {0.5, 0.25, 0.25} : new double[] {0.65, 0.35});
    process.add(mixer);
    process.add(split);
    Recycle first = new Recycle("red" + suffix);
    first.addStream(split.getSplitStream(0));
    first.setOutletStream(tear);
    first.setTolerance(1e-9);
    first.setAccelerationMethod(AccelerationMethod.DIRECT_SUBSTITUTION);
    process.add(first);
    if (two) {
      Recycle second = new Recycle("blue" + suffix);
      second.addStream(split.getSplitStream(1));
      second.setOutletStream(other);
      second.setTolerance(1e-9);
      second.setAccelerationMethod(AccelerationMethod.DIRECT_SUBSTITUTION);
      process.add(second);
    }
    return first;
  }

  /** Verify that a single closed loop works without any identification by equipment name. */
  @Test
  void singleRecycleImprovesPassCountWithoutChangingProduct() {
    ProcessSystem direct = new ProcessSystem();
    assertFalse(direct.isUseAndersonRecycleAcceleration());
    Recycle a = loop(direct, "1", false, false);
    direct.run();
    ProcessSystem accelerated = new ProcessSystem();
    Recycle b = loop(accelerated, "renamed", false, false);
    accelerated.setUseAndersonRecycleAcceleration(true);
    accelerated.run();
    assertTrue(direct.solved());
    assertTrue(accelerated.solved());
    assertEquals(0, direct.getLastAndersonUpdates());
    assertEquals(1, accelerated.getLastAndersonGroups());
    assertTrue(accelerated.getLastAndersonUpdates() > 0);
    assertTrue(b.getIterations() < a.getIterations());
    double expected = 100 * 0.65 / 0.35;
    assertEquals(expected, a.getOutletStream().getFlowRate("kg/hr"), 1e-4);
    assertEquals(expected, b.getOutletStream().getFlowRate("kg/hr"), 1e-4);
    assertEquals(a.getOutletStream().getFlowRate("kg/hr"), b.getOutletStream().getFlowRate("kg/hr"), 1e-4);
    assertEquals(0.7, b.getOutletStream().getFluid().getMolarComposition()[0], 1e-6);
    assertEquals(12, b.getOutletStream().getPressure("bara"), 1e-8);
  }

  /**
   * Check graph discovery for three recycles and two fluids, including a topology edit.
   *
   * @throws InterruptedException if the hybrid solve is cancelled
   */
  @Test
  void separateAndCoupledBlocksSurviveTopologyEdits() throws InterruptedException {
    ProcessSystem p = new ProcessSystem();
    p.setUseAndersonRecycleAcceleration(true);
    Recycle a = loop(p, "A", false, true);
    p.runHybrid(UUID.randomUUID());
    assertTrue(p.solved());
    assertEquals(1, p.getLastAndersonGroups());
    assertTrue(p.getLastAndersonUpdates() > 0);
    Recycle b = loop(p, "B", true, false);
    p.runHybrid(UUID.randomUUID());
    assertEquals(2, p.getLastAndersonGroups());
    assertTrue(p.solved());
    assertTrue(p.getLastAndersonUpdates() > 0);
    assertEquals(200, a.getOutletStream().getFlowRate("kg/hr"), 1e-4);
    assertEquals(100 * .65 / .35, b.getOutletStream().getFlowRate("kg/hr"), 1e-4);
    assertEquals(3, b.getOutletStream().getFluid().getNumberOfComponents());
    assertEquals(0.1, b.getOutletStream().getFluid().getMolarComposition()[2], 1e-8);
  }

  /** A one-way transfer keeps histories independent. Only a return path couples the two blocks. */
  @Test
  void groupingFollowsFeedbackWhenExistingEquipmentIsRewired() {
    ProcessSystem p = new ProcessSystem();
    Recycle a = loop(p, "east", false, false);
    Recycle b = loop(p, "west", false, false);
    RecycleController controller = new RecycleController();
    controller.addRecycle(a);
    controller.addRecycle(b);
    controller.init();
    Mixer east = (Mixer) p.getUnit("mixeast");
    Mixer west = (Mixer) p.getUnit("mixwest");
    Splitter fromEast = (Splitter) p.getUnit("spliteast");
    Splitter fromWest = (Splitter) p.getUnit("splitwest");
    Splitter transfer = new Splitter("transfer", fromEast.getSplitStream(1), 2);
    transfer.setSplitFactors(new double[] {0.25, 0.75});
    p.add(transfer);
    assertEquals(2, new AndersonRecycleAcceleration(p.getRecycleBlocks(), controller).getGroupCount());

    west.addStream(transfer.getSplitStream(0));
    p.invalidateGraph();
    assertEquals(2, new AndersonRecycleAcceleration(p.getRecycleBlocks(), controller).getGroupCount());

    east.addStream(fromWest.getSplitStream(1));
    p.invalidateGraph();
    assertEquals(1, new AndersonRecycleAcceleration(p.getRecycleBlocks(), controller).getGroupCount());
  }

  /** An explicitly configured per-loop method takes precedence. */
  @Test
  void noStackingIndividualMethods() {
    ProcessSystem p = new ProcessSystem();
    Recycle r = loop(p, "A", false, false);
    r.setAccelerationMethod(AccelerationMethod.WEGSTEIN);
    p.setUseAndersonRecycleAcceleration(true);
    p.run();
    assertTrue(p.solved());
    assertEquals(0, p.getLastAndersonUpdates());
  }

  /** A recycle's own acceleration setting and loop-compressor deferral take precedence. */
  @Test
  void otherAccelerationOptionsTakePrecedence() {
    for (int option = 0; option < 3; option++) {
      ProcessSystem p = new ProcessSystem();
      Recycle r = loop(p, "A", false, false);
      if (option == 0) {
        r.setAdaptiveAcceleration(true);
      } else if (option == 1) {
        r.setFlowAcceleration(true);
      } else {
        p.setDeferLoopCompressors(true);
      }
      p.setUseAndersonRecycleAcceleration(true);
      p.run();
      assertTrue(p.solved());
      assertEquals(0, p.getLastAndersonUpdates());
      assertEquals(100 * 0.65 / 0.35, r.getOutletStream().getFlowRate("kg/hr"), 1e-4);
    }
  }

  /** Fixed outlet flow remains a constraint when the composition is accelerated. */
  @Test
  void respectsFixedOutletRateAndPressure() {
    ProcessSystem p = new ProcessSystem();
    Recycle r = loop(p, "constraints", false, false);
    r.setDownstreamProperty("flow rate");
    p.setUseAndersonRecycleAcceleration(true);
    p.run();
    assertTrue(p.solved());
    assertTrue(p.getLastAndersonUpdates() > 0);
    assertEquals(45, r.getOutletStream().getFlowRate("kg/hr"), 1e-8);
    assertEquals(12, r.getOutletStream().getPressure("bara"), 1e-8);
    assertEquals(.7, r.getOutletStream().getFluid().getMolarComposition()[0], 1e-6);
  }

  /** Even inside one coupled block, never extrapolate across different priority levels. */
  @Test
  void prioritiesAreIndependentAndCoordinatedBroydenTakesPrecedence() {
    ProcessSystem p = new ProcessSystem();
    Recycle a = loop(p, "priorities", false, true);
    Recycle b = (Recycle) p.getUnit("bluepriorities");
    RecycleController controller = new RecycleController();
    controller.addRecycle(a);
    controller.addRecycle(b);
    controller.init();
    assertEquals(1, new AndersonRecycleAcceleration(p.getRecycleBlocks(), controller).getGroupCount());
    b.setPriority(a.getPriority() + 1);
    controller.init();
    assertEquals(2, new AndersonRecycleAcceleration(p.getRecycleBlocks(), controller).getGroupCount());
    controller.setUseCoordinatedAcceleration(true);
    assertEquals(0, new AndersonRecycleAcceleration(p.getRecycleBlocks(), controller).getGroupCount());
  }

  /** A feed-forward flowsheet has no history to update. */
  @Test
  void noLoopDoesNothing() {
    ProcessSystem p = new ProcessSystem();
    p.setUseAndersonRecycleAcceleration(true);
    p.add(stream("inlet", 100, .5, false));
    p.run();
    assertTrue(p.solved());
    assertEquals(0, p.getLastAndersonGroups());
    assertEquals(0, p.getLastAndersonUpdates());
  }
}
