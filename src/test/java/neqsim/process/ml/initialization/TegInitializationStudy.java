package neqsim.process.ml.initialization;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.ml.initialization.TegProcess.Conditions;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Opt-in benchmark of starts at previously unseen TEG operating points. Ordinary test runs do not time the JVM.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class TegInitializationStudy {
  private static final Logger logger = LogManager.getLogger(TegInitializationStudy.class);
  private static final Gson JSON = new Gson();
  private static final Conditions[] TEST = {new Conditions(55.4, 32.25, 162000, 5450, 56.5, .00061, 202.2),
      new Conditions(52.4, 33.0, 169000, 5130, 59, .000573, 203.4),
      new Conditions(58, 30.9, 151000, 5660, 52.5, .000628, 200.4),
      new Conditions(57.2, 32.9, 166000, 5620, 58.6, .000622, 203.1)};

  /** No instances. */
  private TegInitializationStudy() {
  }

  /**
   * Build the center and an orthogonal 16-run two-level design with seven independent factors.
   *
   * @param k zero for the center, 1 through 16 for the design
   * @return training conditions
   */
  static Conditions design(int k) {
    double[] x = TegProcess.nominal().vector();
    double[] spread = {4, 1.5, 12000, 350, 5, .00004, 2};
    int[] masks = {1, 2, 4, 8, 7, 11, 13};
    if (k != 0)
      for (int i = 0; i < x.length; i++)
        x[i] += spread[i] * (Integer.bitCount((k - 1) & masks[i]) % 2 == 1 ? 1 : -1);
    return new Conditions(x[0], x[1], x[2], x[3], x[4], x[5], x[6]);
  }

  /**
   * Record a converged state and timing. The table includes every stream phase count.
   *
   * @param mode starting method
   * @param seconds elapsed including start preparation and verification
   * @param solveSeconds rigorous solve only
   * @param iterations calls on the stripping return
   * @param closure boundary residuals
   * @param fields reported physical variables
   * @author NeqSim contributors
   * @version 1.0
   */
  record Row(String mode, double seconds, double solveSeconds, int iterations, double[] closure,
      Map<String, Double> fields) {
  }

  /**
   * Collect test quantities from a solved plant using identical units for every mode.
   *
   * @param p accepted process
   * @return named output vector
   */
  static Map<String, Double> results(TegProcess p) {
    Map<String, Double> f = new LinkedHashMap<>();
    f.put("dryWaterPpm", 1e6 * p.z(p.absorber.getGasOutStream(), 1));
    f.put("leanPurityWtPercent", 100 * p.lean.getFluid().getComponent("TEG").getFlowRate("kg/hr") / p.rate(p.lean));
    f.put("stripWaterFraction", p.z(p.vapour, 1));
    f.put("reboilerW", p.still.getReboiler().getDuty());
    f.put("condenserW", p.still.getCondenser().getDuty());
    f.put("preheatW", p.preheat.getDuty());
    f.put("hex1W", p.hx1.getDuty());
    f.put("hex2W", p.hx2.getDuty());
    f.put("coolerW", p.cooler.getDuty());
    f.put("pumpW", p.pump.getPower());
    int n = 0;
    for (StreamInterface s : p.observed()) {
      String tag = (n++) + ".";
      f.put(tag + "kgH", p.rate(s));
      f.put(tag + "K", s.getTemperature("K"));
      f.put(tag + "bar", s.getPressure("bara"));
      f.put(tag + "phases", (double) s.getFluid().getNumberOfPhases());
      for (int i = 0; i < 3; i++)
        f.put(tag + i + "Fraction", p.z(s, i));
    }
    return f;
  }

  /**
   * Set absolute tolerances before timing. Phase counts must match exactly.
   *
   * @param field key in the named output vector
   * @return maximum absolute deviation
   */
  static double tolerance(String field) {
    if (field.endsWith("phases"))
      return 0;
    if (field.endsWith("bar"))
      return 1e-6;
    if (field.endsWith("kgH"))
      return .05;
    if (field.endsWith("K"))
      return .01;
    if (field.endsWith("W"))
      return 20;
    if (field.endsWith("Ppm"))
      return .02;
    if (field.endsWith("Percent"))
      return .001;
    return 1e-5;
  }

  /**
   * Compare all values to the independently built reference.
   *
   * @param reference cold-start fields
   * @param actual alternate start fields
   * @return mismatches, including nonfinite results
   */
  static List<String> compare(Map<String, Double> reference, Map<String, Double> actual) {
    List<String> failures = new ArrayList<>();
    if (!reference.keySet().equals(actual.keySet()))
      throw new IllegalStateException("Different measurement schema");
    reference.forEach((field, value) -> {
      double delta = Math.abs(actual.get(field) - value);
      if (!(delta <= tolerance(field)))
        failures.add(field + " difference " + delta + " limit " + tolerance(field));
    });
    return failures;
  }

  /**
   * Solve one case from independent starts. Rotate their order. The same input replay is a separate control.
   *
   * @param index held-out point
   * @param lib in-memory training set
   * @param directory directory for the numerical record
   * @throws IOException when a row cannot be saved
   */
  static void measure(int index, TegStartLibrary lib, Path directory) throws IOException {
    Path file = directory.resolve("case-" + index + ".jsonl");
    if (Files.exists(file))
      throw new IOException("Use an empty output directory: " + file);
    Conditions x = TEST[index];
    TegProcess previous = new TegProcess(TegProcess.nominal());
    if (lib.initialize(previous, true) != TegStartLibrary.Start.NEAREST)
      throw new IllegalStateException("Need a nominal reference");
    String key = previous.configuration();
    previous.run();
    previous.verify();
    if (!key.equals(previous.configuration()))
      throw new IllegalStateException("Process signature changed after solve");
    String[] modes = {"cold", "warm", "nearest", "learned"};
    Map<String, Row> output = new LinkedHashMap<>();
    List<String> failures = new ArrayList<>();
    for (int k = 0; k < 4; k++) {
      String mode = modes[(index + k) % 4];
      try {
        long before = System.nanoTime();
        TegProcess p;
        if (mode.equals("warm")) {
          p = previous;
          p.setConditions(x);
        } else {
          p = new TegProcess(x);
          if (mode.equals("nearest") && lib.initialize(p, true) != TegStartLibrary.Start.NEAREST)
            throw new IllegalStateException("No nearest seed");
          if (mode.equals("learned") && p.initializeFrom(lib) != TegStartLibrary.Start.LEARNED)
            throw new IllegalStateException("No ML seed");
        }
        Row row = solve(p, x, mode, before);
        output.put(mode, row);
        Files.writeString(file, JSON.toJson(row) + System.lineSeparator(), StandardOpenOption.CREATE,
            StandardOpenOption.APPEND);
      } catch (RuntimeException failure) {
        logger.error("Rejected {} at case {}", mode, index, failure);
        failures.add(mode + " failed");
      }
    }
    if (output.containsKey("warm")) {
      Row unchanged = solve(previous, x, "unchanged", System.nanoTime());
      output.put("unchanged", unchanged);
      Files.writeString(file, JSON.toJson(unchanged) + System.lineSeparator(), StandardOpenOption.APPEND);
    }
    if (!output.containsKey("cold"))
      throw new IllegalStateException("No reference solve " + index);
    for (Row row : output.values()) {
      List<String> diff = compare(output.get("cold").fields(), row.fields());
      if (!diff.isEmpty())
        failures.add(row.mode() + " " + diff);
    }
    if (!failures.isEmpty())
      throw new IllegalStateException(index + " " + failures);
  }

  /**
   * Time through validation, including state injection and excluding output formatting.
   *
   * @param p process under test
   * @param x expected operating specifications
   * @param mode method name
   * @param before timer before initialization
   * @return accepted solve metrics
   */
  private static Row solve(TegProcess p, Conditions x, String mode, long before) {
    long begin = System.nanoTime();
    p.run();
    double solver = (System.nanoTime() - begin) / 1e9;
    p.verify();
    double[] target = x.vector(), observed = p.conditions().vector();
    for (int j = 0; j < target.length; j++) {
      if (!(Math.abs(target[j] - observed[j]) <= 1e-9 * Math.max(1, Math.abs(target[j]))))
        throw new IllegalStateException("Changed input " + j);
    }
    double total = (System.nanoTime() - before) / 1e9;
    logger.info("{} {} s, stripping recycle iterations {}", mode, total, p.loops[1].getIterations());
    return new Row(mode, total, solver, p.loops[1].getIterations(), p.closure(), results(p));
  }

  /**
   * Train on 17 independent cases or evaluate the stored model. A numeric mode selects one holdout.
   *
   * @param args train, evaluate or zero-based case number, followed by model file and optional results directory
   * @throws IOException if the data cannot be read or saved
   */
  public static void main(String[] args) throws IOException {
    Path file = Path.of(args[1]);
    if (args[0].equals("train")) {
      if (Files.exists(file))
        throw new IOException("Choose a new training file");
      TegStartLibrary lib = new TegStartLibrary();
      for (int k = 0; k <= 16; k++) {
        try {
          new TegProcess(design(k)).learn(lib);
          lib.save(file);
        } catch (RuntimeException failure) {
          logger.error("Rejected training point {}", k, failure);
        }
      }
      if (lib.size() < 9)
        throw new IllegalStateException("Insufficient accepted training points");
      return;
    }
    Path directory = Files.createDirectories(Path.of(args[2]));
    TegStartLibrary lib = TegStartLibrary.load(file);
    if (args[0].equals("evaluate")) {
      for (int i = 0; i < TEST.length; i++)
        measure(i, lib, directory);
    } else {
      measure(Integer.parseInt(args[0]), lib, directory);
    }
  }
}
