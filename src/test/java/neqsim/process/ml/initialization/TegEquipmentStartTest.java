package neqsim.process.ml.initialization;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import neqsim.process.equipment.FlashTemperatureStart;
import neqsim.process.ml.initialization.TegProcess.EquipmentMode;
import neqsim.process.ml.initialization.TegStartLibrary.Start;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Check archive compatibility and the separation of flash estimates from process specifications.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class TegEquipmentStartTest {
  @TempDir
  Path directory;

  /**
   * Load a fixture without ever reading the held-out cases.
   *
   * @param name training bank file
   * @return saved examples
   * @throws IOException when unavailable
   */
  private TegStartLibrary bank(String name) throws IOException {
    Path file = directory.resolve(name);
    try (var in = getClass().getResourceAsStream(name)) {
      Files.copy(java.util.Objects.requireNonNull(in), file);
    }
    return TegStartLibrary.load(file);
  }

  /**
   * Keep the original guesses and every external set point identical under all four policies.
   *
   * @throws IOException on fixture error
   */
  @Test
  void preservesOriginalTargets() throws IOException {
    TegStartLibrary legacy = bank("TEG-examples.json");
    TegStartLibrary extended = bank("TEG-equipment.json");
    assertFalse(legacy.hasEquipmentStarts());
    assertTrue(extended.hasEquipmentStarts());
    assertEquals(16, extended.size());
    var point = new TegProcess.Conditions(52.4, 33, 169000, 5130, 59, .000573, 203.4);
    TegProcess baseline = new TegProcess(point);
    assertEquals(Start.LEARNED, baseline.initializeFrom(legacy));
    Path saved = directory.resolve("equipment.json");
    extended.save(saved);
    for (EquipmentMode mode : EquipmentMode.values()) {
      TegProcess candidate = new TegProcess(point);
      assertEquals(Start.LEARNED, candidate.initializeFrom(TegStartLibrary.load(saved), mode));
      assertArrayEquals(baseline.capture(), candidate.capture(), 1e-8);
      assertEquals(baseline.still.getCondenser().getEnergyStream().getDuty(),
          candidate.still.getCondenser().getEnergyStream().getDuty(), 1e-8);
      assertArrayEquals(point.vector(), candidate.conditions().vector(), 1e-8);
      assertFalse(candidate.getRunStatus().isSuccess());
    }
    assertThrows(IllegalArgumentException.class, () -> new TegProcess(point).learnWithEquipment(legacy));
  }

  /**
   * Reject an invalid extended target before altering a process.
   *
   * @throws IOException on fixture error
   */
  @Test
  void rejectsInvalidEquipmentTemperature() throws IOException {
    TegStartLibrary extended = bank("TEG-equipment.json");
    TegProcess process = new TegProcess(TegProcess.nominal());
    assertEquals(Start.LEARNED, process.initializeFrom(extended));
    double[] y = java.util.Arrays.copyOf(process.capture(), 26);
    java.util.Arrays.fill(y, 21, 26, 320);
    y[25] = Double.NaN;
    assertThrows(IllegalArgumentException.class,
        () -> extended.add(process.configuration(), process.conditions().vector(), y));
    assertEquals(16, extended.size());
    assertThrows(IllegalArgumentException.class, () -> process.hx1.initializeOutletFlashes(-1, 400));
  }

  /**
   * Never overwrite a manually initialized return stream or an explicit condenser feedback duty.
   *
   * @throws IOException on fixture error
   */
  @Test
  void explicitReturnTakesPriority() throws IOException {
    var library = bank("TEG-equipment.json");
    var manual = new TegProcess(TegProcess.nominal());
    manual.vapour.setTemperature(188, "C");
    double[] before = manual.capture();
    assertEquals(Start.EXPLICIT_START, manual.initializeFrom(library, EquipmentMode.LEARNED_ONCE));
    assertArrayEquals(before, manual.capture());
    assertEquals(188, manual.vapour.getTemperature("C"), 1e-9);
    var duty = new TegProcess(TegProcess.nominal());
    duty.still.getCondenser().getEnergyStream().setDuty(-7250.0);
    assertEquals(Start.EXPLICIT_START, library.initialize(duty, true));
    assertEquals(-7250.0, duty.still.getCondenser().getEnergyStream().getDuty());
    var changed = new TegProcess(TegProcess.nominal());
    var request = new TegProcess.Conditions(52.4, 33, 169000, 5130, 59, .000573, 203.4);
    changed.setConditions(request);
    assertEquals(Start.LEARNED, changed.initializeFrom(library, EquipmentMode.LEARNED_ONCE));
    assertArrayEquals(request.vector(), changed.conditions().vector(), 1e-8);
  }

  /** The first guess can be consumed once or replaced by the last successful value. */
  @Test
  void consumedOnceOrReused() {
    SystemSrkEos feed = new SystemSrkEos(310, 20);
    feed.addComponent("methane", 1);
    feed.setMixingRule(2);
    new neqsim.thermodynamicoperations.ThermodynamicOperations(feed).TPflash();
    feed.init(2);
    for (boolean entropy : new boolean[] {false, true}) {
      double target = entropy ? feed.getEntropy() : feed.getEnthalpy();
      for (boolean reuse : new boolean[] {false, true}) {
        FlashTemperatureStart start = new FlashTemperatureStart(311, reuse);
        for (int i = 0; i < 2; i++) {
          var result = start.solve(feed.clone(), target, entropy);
          assertEquals(310, result.getTemperature(), 1e-5);
        }
        assertEquals(reuse ? 2 : 1, start.accepted());
      }
      FlashTemperatureStart bad = new FlashTemperatureStart(410, false);
      assertEquals(310, bad.solve(feed.clone(), target, entropy).getTemperature(), 1e-5);
      assertEquals(0, bad.accepted());
    }
  }

  /**
   * Learn after a verified cold solve and independently evaluate the previously held-out point.
   *
   * @throws IOException on fixture error
   */
  @Test
  @EnabledIfSystemProperty(named = "teg.equipment.integration", matches = "true")
  void verifiedColdTrainingAndLearnedSolve() throws IOException {
    var point = new TegProcess.Conditions(52.4, 33, 169000, 5130, 59, .000573, 203.4);
    TegProcess cold = new TegProcess(point);
    TegStartLibrary example = new TegStartLibrary();
    cold.learnWithEquipment(example);
    assertTrue(example.hasEquipmentStarts());
    assertEquals(Start.NEAREST, new TegProcess(point).initializeFrom(example, EquipmentMode.LEARNED_ONCE));
    var result = TegProcess.solveWith(point, bank("TEG-equipment.json"), EquipmentMode.LEARNED_REUSE);
    assertEquals(Start.LEARNED, result.start());
    for (int accepted : result.process().acceptedEquipmentStarts()) {
      assertTrue(accepted > 0);
    }
    var differences = TegInitializationStudy.compare(TegInitializationStudy.results(cold),
        TegInitializationStudy.results(result.process()));
    assertTrue(differences.isEmpty(), differences.toString());
  }
}
