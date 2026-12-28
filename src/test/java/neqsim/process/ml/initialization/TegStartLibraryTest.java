package neqsim.process.ml.initialization;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.HashMap;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.ml.initialization.TegStartLibrary.Start;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guard experimental TEG starts against silent changes in the problem or in the accepted solution.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class TegStartLibraryTest {
  @TempDir
  Path directory;

  /**
   * Reload only the training cases. No validation outputs are contained in the archive.
   *
   * @return saved examples
   * @throws IOException when the fixture is unreadable
   */
  private TegStartLibrary examples() throws IOException {
    Path file = directory.resolve("training.json");
    try (var in = getClass().getResourceAsStream("TEG-examples.json")) {
      Files.copy(java.util.Objects.requireNonNull(in), file);
    }
    return TegStartLibrary.load(file);
  }

  /** Check rejection of nonphysical feed specifications and empty libraries. */
  @Test
  void noExamplesOrInvalidFeed() {
    TegProcess process = new TegProcess(TegProcess.nominal());
    double[] before = process.capture();
    assertEquals(Start.EMPTY, process.initializeFrom(new TegStartLibrary()));
    assertArrayEquals(before, process.capture());
    assertThrows(IllegalArgumentException.class, () -> new TegProcess.Conditions(55, 32, 100, 40, 0, .001, 201));
    assertThrows(IllegalArgumentException.class, () -> new TegProcess.Conditions(55, 32, 100, 40, 1, Double.NaN, 201));
    assertThrows(IllegalStateException.class, process::verify);
  }

  /**
   * Loading and saving must preserve the seed, retain the seven specifications and leave solver flags unset.
   *
   * @throws IOException on persistence error
   */
  @Test
  void dataRoundTrip() throws IOException {
    TegStartLibrary lib = examples();
    assertEquals(16, lib.size());
    Path saved = directory.resolve("round-trip.json");
    lib.save(saved);
    TegProcess a = new TegProcess(TegProcess.nominal());
    TegProcess b = new TegProcess(TegProcess.nominal());
    double[] x = a.conditions().vector();
    double[] initial = a.capture();
    assertEquals(Start.LEARNED, a.initializeFrom(lib));
    assertEquals(Start.LEARNED, b.initializeFrom(TegStartLibrary.load(saved)));
    assertArrayEquals(a.capture(), b.capture(), 1e-10);
    assertArrayEquals(x, a.conditions().vector(), 1e-8);
    assertFalse(a.getRunStatus().isSuccess());
    assertTrue(Math.abs(initial[8] - a.capture()[8]) > .1);
    assertTrue(a.still.getCondenser().getEnergyStream().getDuty() < 0);
    Files.writeString(saved, "{}");
    assertThrows(IOException.class, () -> TegStartLibrary.load(saved));
  }

  /**
   * An extra exchanger, a changed effectiveness or a different flash setting invalidates a stored solution.
   *
   * @throws IOException on fixture error
   */
  @Test
  void changedStructureOrModel() throws IOException {
    TegStartLibrary lib = examples();
    TegProcess modified = new TegProcess(TegProcess.nominal());
    modified.add(new HeatExchanger("New exchanger", modified.feed, modified.lean));
    double[] before = modified.capture();
    assertEquals(Start.DIFFERENT_CONFIGURATION, modified.initializeFrom(lib));
    assertArrayEquals(before, modified.capture());
    assertThrows(IllegalArgumentException.class, () -> modified.learn(lib));
    TegProcess other = new TegProcess(TegProcess.nominal());
    other.hx1.setThermalEffectiveness(.37);
    assertEquals(Start.DIFFERENT_CONFIGURATION, other.initializeFrom(lib));
    TegProcess single = new TegProcess(TegProcess.nominal());
    single.feed.getFluid().setMultiPhaseCheck(false);
    assertEquals(Start.DIFFERENT_CONFIGURATION, single.initializeFrom(lib));
    assertEquals(16, lib.size());
  }

  /**
   * Extrapolation is refused without changing any tear or condenser duty.
   *
   * @throws IOException on fixture error
   */
  @Test
  void noExtrapolation() throws IOException {
    TegProcess p = new TegProcess(new TegProcess.Conditions(65, 32, 160000, 5400, 56, .0006, 202));
    double[] initial = p.capture();
    double duty = p.still.getCondenser().getEnergyStream().getDuty();
    assertEquals(Start.OUTSIDE_RANGE, p.initializeFrom(examples()));
    assertArrayEquals(initial, p.capture());
    assertEquals(duty, p.still.getCondenser().getEnergyStream().getDuty());
  }

  /** A different phase count, a failed measurement and small but excessive discrepancies must all fail. */
  @Test
  void equalityGateRejectsEachMismatch() {
    Map<String, Double> expected = Map.of("1.phases", 1.0, "dryWaterPpm", 100.0, "stripWaterFraction", .2, "hex1W",
        250000.0);
    var actual = new HashMap<>(expected);
    assertTrue(TegInitializationStudy.compare(expected, actual).isEmpty());
    actual.put("1.phases", 2.0);
    actual.put("dryWaterPpm", 100.021);
    actual.put("stripWaterFraction", .200011);
    actual.put("hex1W", Double.NaN);
    assertEquals(4, TegInitializationStudy.compare(expected, actual).size());
  }

  /**
   * Compare a full cold solve with a seed learned from other points, including every observed stream.
   *
   * @throws IOException on fixture error
   */
  @Test
  @EnabledIfSystemProperty(named = "teg.integration", matches = "true")
  void compareIndependentSolutions() throws IOException {
    TegProcess.Conditions point = new TegProcess.Conditions(55.4, 32.25, 162000, 5450, 56.5, .00061, 202.2);
    TegProcess cold = new TegProcess(point);
    String key = cold.configuration();
    TegStartLibrary one = cold.learn();
    assertEquals(1, one.size());
    assertEquals(key, cold.configuration());
    assertEquals(Start.NEAREST, new TegProcess(point).initializeFrom(one));
    var solution = TegProcess.solveWith(point, examples());
    assertEquals(Start.LEARNED, solution.start());
    var differences = TegInitializationStudy.compare(TegInitializationStudy.results(cold),
        TegInitializationStudy.results(solution.process()));
    assertTrue(differences.isEmpty(), differences.toString());
  }
}
