package neqsim.process.ml.initialization;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.apache.commons.math3.linear.Array2DRowRealMatrix;
import org.apache.commons.math3.linear.SingularValueDecomposition;
import neqsim.thermo.system.SystemInterface;

/**
 * Experimental warm-start examples for one TEG configuration. Fits a small single hidden layer network with fixed
 * nonlinear features, a linear skip connection and a ridge-trained output layer. Its supervised target is the converged
 * iterate (zero unrolled steps), not the final gas quality. The next step is always a rigorous process solve. The
 * library is intended for single-threaded use.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class TegStartLibrary {
  private static final int INPUTS = 7;
  private static final int OUTPUTS = 21;
  private static final int EXTENDED_OUTPUTS = 26;
  private static final int HIDDEN = 12;
  private static final int FORMAT = 1;
  private static final int MIN_FIT = INPUTS + 2;
  private final List<Example> examples = new ArrayList<>();
  private String configuration;
  private double[][] weights;
  private final double[] lo = new double[INPUTS];
  private final double[] hi = new double[INPUTS];

  /**
   * Start selection observable by callers.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  public enum Start {
    LEARNED, NEAREST, EMPTY, DIFFERENT_CONFIGURATION, OUTSIDE_RANGE, INVALID_GUESS, EXPLICIT_START, RETRIED_COLD;

    /**
     * Was the solution initialized with a saved or predicted state?
     *
     * @return true for numerical seeds
     */
    public boolean seeded() {
      return this == LEARNED || this == NEAREST;
    }
  }

  /**
   * One successful solve in numeric units, without any mutable thermodynamic objects.
   *
   * @param x operating conditions
   * @param y converged seed
   * @author NeqSim contributors
   * @version 1.0
   */
  private record Example(double[] x, double[] y) {
  }

  /**
   * Data-only storage format.
   *
   * @param version file schema
   * @param key flowsheet identity
   * @param rows validated conditions and solutions
   * @author NeqSim contributors
   * @version 1.0
   */
  private record Archive(int version, String key, List<Example> rows) {
  }

  /**
   * Number of distinct solved cases.
   *
   * @return size of the local bank
   */
  public int size() {
    return examples.size();
  }

  /**
   * Check whether the bank also contains the five additional equipment temperatures.
   *
   * @return true for a nonempty extended bank
   */
  public boolean hasEquipmentStarts() {
    return !examples.isEmpty() && examples.get(0).y.length == EXTENDED_OUTPUTS;
  }

  /**
   * Prevent a changed flowsheet from silently contaminating old examples.
   *
   * @param key configuration of the proposed example
   */
  void requireCompatible(String key) {
    if (configuration != null && !configuration.equals(key))
      throw new IllegalArgumentException("Use a new library for a changed flowsheet");
  }

  /**
   * Validate input and target shape and keep a single copy of each operating point.
   *
   * @param key process configuration
   * @param x operating conditions
   * @param y verified solution
   */
  void add(String key, double[] x, double[] y) {
    requireCompatible(key);
    if (!examples.isEmpty() && (y == null || y.length != examples.get(0).y.length)) {
      throw new IllegalArgumentException("Use separate libraries for process and equipment training");
    }
    if (key == null || key.isEmpty() || x == null || x.length != INPUTS || !valid(y) || Math.abs(x[3] - y[1]) > 0.05) {
      throw new IllegalArgumentException("Invalid TEG example");
    }
    new TegProcess.Conditions(x[0], x[1], x[2], x[3], x[4], x[5], x[6]);
    for (Example row : examples)
      if (Arrays.equals(row.x, x))
        return;
    configuration = key;
    for (int i = 0; i < INPUTS; i++) {
      lo[i] = examples.isEmpty() ? x[i] : Math.min(lo[i], x[i]);
      hi[i] = examples.isEmpty() ? x[i] : Math.max(hi[i], x[i]);
    }
    examples.add(new Example(x.clone(), y.clone()));
    weights = null;
  }

  /**
   * Reject nonphysical values before mutating equipment.
   *
   * @param y candidate seed
   * @return whether it is usable for this template
   */
  private static boolean valid(double[] y) {
    if (y == null || (y.length != OUTPUTS && y.length != EXTENDED_OUTPUTS) || !(y[20] < 0) || !Double.isFinite(y[20]))
      return false;
    for (int i = OUTPUTS; i < y.length; i++) {
      if (!(y[i] > 273 && y[i] < 550)) {
        return false;
      }
    }
    for (int j = 0; j < 20; j += 5) {
      if (!(y[j] > 273 && y[j] < 550 && y[j + 1] > 0 && Double.isFinite(y[j + 1])))
        return false;
      double sum = 0;
      for (int i = j + 2; i < j + 5; i++) {
        if (!(y[i] >= 0 && y[i] <= 1))
          return false;
        sum += y[i];
      }
      if (Math.abs(sum - 1) > 1e-7)
        return false;
    }
    return y[4] > .50 && y[14] > .50 && y[19] > .50 && y[7] > 0;
  }

  /**
   * Persist portable examples only, never a serialized flowsheet or executable model.
   *
   * @param file destination JSON file
   * @throws IOException if the write fails
   */
  public void save(Path file) throws IOException {
    if (size() == 0)
      throw new IllegalStateException("No validated cases");
    Files.writeString(file, new Gson().toJson(new Archive(hasEquipmentStarts() ? 2 : FORMAT, configuration, examples)),
        StandardCharsets.UTF_8);
  }

  /**
   * Read a local library. Refitting the small output matrix needs no simulator runs.
   *
   * @param file local data file
   * @return restored examples
   * @throws IOException for unreadable, incompatible or invalid data
   */
  public static TegStartLibrary load(Path file) throws IOException {
    try {
      Archive saved = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Archive.class);
      if (saved == null || (saved.version != FORMAT && saved.version != 2) || saved.rows == null
          || saved.rows.isEmpty())
        throw new IOException("Unknown or empty TEG library");
      TegStartLibrary lib = new TegStartLibrary();
      for (Example row : saved.rows) {
        if (row == null || row.y == null || row.y.length != (saved.version == 2 ? EXTENDED_OUTPUTS : OUTPUTS))
          throw new IOException("Missing TEG example");
        lib.add(saved.key, row.x, row.y);
      }
      return lib;
    } catch (IllegalArgumentException | JsonParseException ex) {
      throw new IOException("Invalid TEG library", ex);
    }
  }

  /**
   * Standardize using training limits only.
   *
   * @param x operating point
   * @return scaled values, with zeros for constant features
   */
  private double[] scale(double[] x) {
    double[] u = new double[INPUTS];
    for (int i = 0; i < INPUTS; i++) {
      double width = hi[i] - lo[i];
      if (width > 1e-10 * Math.max(1, hi[i]))
        u[i] = 2 * (x[i] - lo[i]) / width - 1;
    }
    return u;
  }

  /**
   * Fixed hidden layer gives a deterministic small-sample fit with nonlinear interactions.
   *
   * @param x operating conditions
   * @return intercept, standardized inputs and tanh features
   */
  private double[] features(double[] x) {
    double[] u = scale(x);
    double[] row = new double[1 + INPUTS + HIDDEN];
    row[0] = 1;
    System.arraycopy(u, 0, row, 1, INPUTS);
    Random random = new Random(38171);
    for (int h = 0; h < HIDDEN; h++) {
      double v = random.nextGaussian() * .4;
      for (double value : u)
        v += .32 * random.nextGaussian() * value;
      row[1 + INPUTS + h] = Math.tanh(v);
    }
    return row;
  }

  /**
   * Train the output layer by regularized least squares. Express predicted return rates relative to the external flows,
   * so changing the circulation rate cannot be mistaken for a free variable.
   */
  private void fit() {
    int cols = 1 + INPUTS + HIDDEN;
    double[][] a = new double[size() + cols - 1][cols];
    double[][] b = new double[a.length][examples.get(0).y.length];
    for (int i = 0; i < size(); i++) {
      Example row = examples.get(i);
      a[i] = features(row.x);
      b[i] = row.y.clone();
      b[i][6] /= row.x[4];
      b[i][11] /= row.x[3];
      b[i][16] /= row.x[3];
    }
    for (int j = 1; j < cols; j++)
      a[size() + j - 1][j] = j <= INPUTS ? 0.005 : 0.3;
    weights = new SingularValueDecomposition(new Array2DRowRealMatrix(a, false)).getSolver()
        .solve(new Array2DRowRealMatrix(b, false)).getData();
  }

  /**
   * Predict only internal variables, preserving the specified circulation and shared lean composition.
   *
   * @param x requested operating point
   * @return predicted internal state
   */
  private double[] predict(double[] x) {
    if (weights == null)
      fit();
    double[] f = features(x);
    double[] y = new double[weights[0].length];
    for (int i = 0; i < f.length; i++)
      for (int k = 0; k < y.length; k++)
        y[k] += f[i] * weights[i][k];
    y[1] = x[3];
    y[6] *= x[4];
    y[11] *= x[3];
    // The two heater sides are joined by an unbranched line. Neither removes mass.
    System.arraycopy(y, 11, y, 16, 4);
    return y;
  }

  /**
   * Find the closest stored condition without inspecting the requested solution.
   *
   * @param x target input vector
   * @return nearest saved state
   */
  private double[] nearest(double[] x) {
    double[] u = scale(x);
    Example closest = examples.get(0);
    double best = Double.POSITIVE_INFINITY;
    for (Example row : examples) {
      double distance = 0;
      double[] v = scale(row.x);
      for (int j = 0; j < INPUTS; j++)
        distance += (u[j] - v[j]) * (u[j] - v[j]);
      if (distance < best) {
        best = distance;
        closest = row;
      }
    }
    return closest.y.clone();
  }

  /**
   * Seed a fresh, compatible flowsheet. No accepted solver flags are fabricated.
   *
   * @param process target
   * @param nearestOnly use the nearest saved example as a control
   * @return selection or reason for retaining the ordinary start
   */
  public Start initialize(TegProcess process, boolean nearestOnly) {
    return initialize(process, nearestOnly, TegProcess.EquipmentMode.PROCESS_ONLY);
  }

  /**
   * Apply the existing process start and optionally seed equipment flashes on the same process.
   *
   * @param process fresh plant
   * @param nearestOnly select a saved example without fitting
   * @param mode independent equipment initialization policy
   * @return process initialization actually applied
   */
  Start initialize(TegProcess process, boolean nearestOnly, TegProcess.EquipmentMode mode) {
    if (mode == null) {
      throw new IllegalArgumentException("Select an equipment initialization mode");
    }
    if (size() == 0)
      return Start.EMPTY;
    if (!configuration.equals(process.configuration()))
      return Start.DIFFERENT_CONFIGURATION;
    if (process.getRunStatus().isSuccess())
      throw new IllegalStateException("Initialize a fresh process before run");
    double[] x = process.conditions().vector();
    for (int j = 0; j < INPUTS; j++) {
      double eps = 1e-10 * Math.max(1, Math.abs(x[j]));
      if (x[j] < lo[j] - eps || x[j] > hi[j] + eps)
        return Start.OUTSIDE_RANGE;
    }
    if (process.hasExplicitReturnGuesses()) {
      return Start.EXPLICIT_START;
    }
    boolean nearest = nearestOnly || size() < MIN_FIT;
    double[] y = nearest ? nearest(x) : predict(x);
    y[1] = x[3];
    if (!valid(y) || y[6] > 10 * x[4] || y[6] < .25 * x[4] || y[11] > 1.5 * x[3] || y[11] < .5 * x[3]
        || y[16] > 1.5 * x[3] || y[16] < .5 * x[3] || -y[20] > x[3] * 200)
      return Start.INVALID_GUESS;
    SystemInterface[] trial = new SystemInterface[process.tears.length];
    for (int i = 0; i < trial.length; i++) {
      int j = i * 5;
      trial[i] = process.tears[i].getFluid().clone();
      trial[i].setMolarComposition(Arrays.copyOfRange(y, j + 2, j + 5));
      trial[i].setTemperature(y[j], "K");
      trial[i].setTotalFlowRate(y[j + 1], "kg/hr");
    }
    for (int i = 0; i < trial.length; i++) {
      process.tears[i].setThermoSystem(trial[i]);
      process.loops[i].setOutletStream(process.tears[i]);
    }
    process.still.getCondenser().getEnergyStream().setDuty(y[20]);
    process.initializeEquipment(mode, y);
    return nearest ? Start.NEAREST : Start.LEARNED;
  }
}
