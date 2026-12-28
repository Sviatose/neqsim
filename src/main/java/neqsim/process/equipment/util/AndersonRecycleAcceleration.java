package neqsim.process.equipment.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.commons.math3.linear.ArrayRealVector;
import org.apache.commons.math3.linear.CholeskyDecomposition;
import org.apache.commons.math3.linear.MatrixUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Solve-local Anderson acceleration for material recycles in strongly connected flowsheet blocks. Only numerical
 * estimates are proposed. The raw recycle residuals remain the convergence criteria.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class AndersonRecycleAcceleration {
  private static final Logger logger = LogManager.getLogger(AndersonRecycleAcceleration.class);
  /** Number of earlier returns kept. More history costs memory and can make the least-squares problem ill-posed. */
  private static final int MEMORY = 6;
  /** Passes after which a group is left to direct substitution, so a slow group cannot be extrapolated forever. */
  private static final int MAX_PASSES = 32;
  /** Added to the diagonal of the normalized least-squares matrix so nearly parallel histories stay solvable. */
  private static final double RIDGE = 2.0e-5;
  /** Largest accepted correction, as a multiple of the latest scaled residual. Larger steps are discarded. */
  private static final double MAX_STEP_FACTOR = 18.0;
  /** Largest accepted temperature change of one return in one step [K]. */
  private static final double MAX_TEMPERATURE_STEP = 5.0;
  /** Largest accepted flow change of one return in one step, as a fraction of the calculated flow. */
  private static final double MAX_FLOW_STEP_FRACTION = 0.4;
  /** Largest accepted deviation of the proposed mole fractions from a sum of one before they are normalized. */
  private static final double MAX_COMPOSITION_SUM_ERROR = 0.01;
  /** The flow is scaled by this multiple of the first return so it does not dominate temperature and composition. */
  private static final double FLOW_SCALE_FACTOR = 10.0;
  private final List<Group> groups = new ArrayList<>();

  /**
   * Construct independent histories using actual recycle identities, in controller order. A block containing several
   * priority levels is split by level.
   *
   * @param blocks components returned by the process graph
   * @param controller initialized controller for the current solve
   */
  public AndersonRecycleAcceleration(List<List<ProcessEquipmentInterface>> blocks, RecycleController controller) {
    if (controller.isUseCoordinatedAcceleration() || !controller.getToleranceProducts().isEmpty()) {
      return;
    }
    for (List<ProcessEquipmentInterface> block : blocks) {
      Set<ProcessEquipmentInterface> members = Collections.newSetFromMap(new IdentityHashMap<>());
      members.addAll(block);
      java.util.Map<Integer, List<Recycle>> priorities = new java.util.LinkedHashMap<>();
      for (Recycle recycle : controller.getRecycles()) {
        if (members.contains(recycle)) {
          priorities.computeIfAbsent(recycle.getPriority(), key -> new ArrayList<>()).add(recycle);
        }
      }
      for (List<Recycle> recycles : priorities.values()) {
        groups.add(new Group(recycles));
      }
    }
  }

  /**
   * Count the discovered SCC and priority groups.
   *
   * @return number of independent histories
   */
  public int getGroupCount() {
    return groups.size();
  }

  /**
   * Advance only complete, unconverged groups at the active level.
   *
   * @param priority current controller priority
   * @return number of accepted group estimates
   */
  public int afterPass(int priority) {
    int updates = 0;
    for (Group group : groups) {
      if (priority != group.priority) {
        group.reset();
      } else if (group.advance()) {
        updates++;
      }
    }
    return updates;
  }

  /**
   * History for a single component and priority, discarded at the end of every solve.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class Group {
    private final List<Recycle> recycles;
    private final int priority;
    private final List<double[]> residuals = new ArrayList<>();
    private final List<double[]> outputs = new ArrayList<>();
    private final int[] iterations;
    private double[] previous;
    private double[] scale;
    private String[][] components;
    private int passes;
    private boolean finished;

    /**
     * Create an empty history. The first physical return establishes the dimensions.
     *
     * @param recycles recycles in controller order
     */
    Group(List<Recycle> recycles) {
      this.recycles = recycles;
      priority = recycles.get(0).getPriority();
      iterations = new int[recycles.size()];
    }

    /** Drop the secant information when the previous state is no longer comparable. */
    private void reset() {
      residuals.clear();
      outputs.clear();
      previous = null;
      components = null;
      scale = null;
    }

    /**
     * Inspect all members before consuming a physical return.
     *
     * @return true if the proposal was published
     */
    private boolean advance() {
      if (finished || ++passes > MAX_PASSES) {
        return false;
      }
      try {
        boolean converged = true;
        for (int j = 0; j < recycles.size(); j++) {
          Recycle r = recycles.get(j);
          int iteration = r.getIterations();
          if (r.getPriority() != priority || r.getOutletStream() == null || !r.isActive() || r.isLockedInactive()
              || r.getAccelerationMethod() != AccelerationMethod.DIRECT_SUBSTITUTION || r.isAdaptiveAcceleration()
              || r.isFlowAcceleration() || iteration <= iterations[j]) {
            reset();
            return false;
          }
          if (iteration != iterations[j] + 1) {
            reset();
          }
          iterations[j] = iteration;
          converged &= r.solved();
        }
        if (converged) {
          reset();
          return false;
        }
        double[] raw = capture();
        if (raw == null) {
          reset();
          return false;
        }
        if (previous == null) {
          previous = raw;
          return false;
        }
        double[] residual = difference(raw, previous);
        for (int i = 0; i < raw.length; i++) {
          residual[i] /= scale[i];
        }
        previous = raw;
        double norm = dot(residual, residual);
        if (!Double.isFinite(norm) || norm < 1.0e-16) {
          reset();
          return false;
        }
        residuals.add(residual);
        outputs.add(raw);
        if (outputs.size() > MEMORY + 1) {
          residuals.remove(0);
          outputs.remove(0);
        }
        if (outputs.size() < 2) {
          return false;
        }
        double[] candidate = extrapolate(outputs, residuals);
        double gainSquared = 0;
        for (int i = 0; i < raw.length; i++) {
          double correction = (candidate[i] - raw[i]) / scale[i];
          gainSquared += correction * correction;
        }
        if (!Double.isFinite(gainSquared) || gainSquared <= 0 || gainSquared > MAX_STEP_FACTOR * MAX_STEP_FACTOR * norm
            || !publish(raw, candidate)) {
          return false;
        }
        previous = candidate;
        return true;
      } catch (RuntimeException ex) {
        logger.warn(
            "Anderson recycle acceleration is off for the rest of this solve for {} because an estimate "
                + "could not be evaluated: {}. The loops continue with direct substitution.",
            recycles.get(0).getName(), ex.getMessage());
        finished = true;
        return false;
      }
    }

    /**
     * Build coordinates from actual fluids, allowing a different component set per recycle. Rates and temperatures are
     * scaled relative to the first usable return.
     *
     * @return physical state or null if no estimate is suitable
     */
    private double[] capture() {
      int size = 0;
      String[][] names = new String[recycles.size()][];
      for (int i = 0; i < recycles.size(); i++) {
        SystemInterface fluid = recycles.get(i).getOutletStream().getFluid();
        names[i] = fluid.getComponentNames().clone();
        size += 2 + names[i].length;
      }
      if (!Arrays.deepEquals(names, components)) {
        reset();
        components = names;
        scale = new double[size];
        Arrays.fill(scale, 1.0);
      }
      double[] values = new double[size];
      int offset = 0;
      for (int i = 0; i < recycles.size(); i++) {
        Recycle recycle = recycles.get(i);
        SystemInterface fluid = recycle.getOutletStream().getFluid();
        double flow = fluid.getFlowRate("kg/hr");
        double temperature = fluid.getTemperature();
        double[] z = fluid.getMolarComposition();
        if (!(flow > recycle.getMinimumFlow() && temperature > 0) || z.length == 0 || z.length != names[i].length) {
          return null;
        }
        if (previous == null) {
          scale[offset] = temperature;
          scale[offset + 1] = FLOW_SCALE_FACTOR * flow;
        }
        values[offset++] = temperature;
        values[offset++] = flow;
        System.arraycopy(z, 0, values, offset, z.length);
        offset += z.length;
      }
      for (double value : values) {
        if (!Double.isFinite(value)) {
          return null;
        }
      }
      return values;
    }

    /**
     * Validate isolated copies at the physical pressure. Publish only after the entire group passes.
     *
     * @param raw measured returns
     * @param next proposal updated to match projected compositions and fixed rates
     * @return true if the group was updated
     */
    private boolean publish(double[] raw, double[] next) {
      SystemInterface[] candidates = new SystemInterface[recycles.size()];
      int offset = 0;
      for (int i = 0; i < recycles.size(); i++) {
        Recycle r = recycles.get(i);
        int end = offset + 2 + components[i].length;
        if (r.getDownstreamProperty().contains("flow rate")) {
          next[offset + 1] = raw[offset + 1];
        }
        double t = next[offset];
        double rate = next[offset + 1];
        if (!(t > 0 && Math.abs(t - raw[offset]) <= MAX_TEMPERATURE_STEP && rate > r.getMinimumFlow()
            && Math.abs(rate - raw[offset + 1]) <= MAX_FLOW_STEP_FRACTION * raw[offset + 1])) {
          return false;
        }
        double[] z = Arrays.copyOfRange(next, offset + 2, end);
        double total = 0;
        for (int j = 0; j < z.length; j++) {
          z[j] = Math.max(0, z[j]);
          total += z[j];
        }
        if (!(total > 0 && Math.abs(total - 1) <= MAX_COMPOSITION_SUM_ERROR)) {
          return false;
        }
        for (int j = 0; j < z.length; j++) {
          z[j] /= total;
        }
        SystemInterface trial = r.getOutletStream().getFluid().clone();
        trial.setMolarComposition(z);
        trial.setTemperature(t);
        trial.setTotalFlowRate(rate, "kg/hr");
        new ThermodynamicOperations(trial).TPflashForModel();
        if (!RecycleController.closesMaterialBalance(trial, z)
            || !(Math.abs(trial.getFlowRate("kg/hr") - rate) <= 1e-9 * Math.max(1, rate))) {
          return false;
        }
        System.arraycopy(z, 0, next, offset + 2, z.length);
        candidates[i] = trial;
        offset = end;
      }
      for (int i = 0; i < candidates.length; i++) {
        recycles.get(i).publishCoordinatedEstimate(candidates[i]);
      }
      return true;
    }
  }

  /**
   * Compute the regularized least-squares correction from normalized residual differences.
   *
   * @param outputs physical returns in chronological order
   * @param residuals scaled residuals in chronological order
   * @return extrapolated next return
   */
  private static double[] extrapolate(List<double[]> outputs, List<double[]> residuals) {
    int m = residuals.size() - 1;
    double[][] delta = new double[m][];
    double[] lengths = new double[m];
    double[] rhs = new double[m];
    double[][] gram = new double[m][m];
    for (int j = 0; j < m; j++) {
      delta[j] = difference(residuals.get(m - j), residuals.get(m - j - 1));
      lengths[j] = Math.max(1e-14, Math.sqrt(dot(delta[j], delta[j])));
      rhs[j] = dot(delta[j], residuals.get(m)) / lengths[j];
      for (int k = 0; k <= j; k++) {
        gram[j][k] = dot(delta[j], delta[k]) / (lengths[j] * lengths[k]);
        gram[k][j] = gram[j][k];
      }
      gram[j][j] += RIDGE;
    }
    double[] coefficient = new CholeskyDecomposition(MatrixUtils.createRealMatrix(gram)).getSolver()
        .solve(new ArrayRealVector(rhs)).toArray();
    double[] result = outputs.get(m).clone();
    for (int j = 0; j < m; j++) {
      double[] change = difference(outputs.get(m - j), outputs.get(m - j - 1));
      for (int k = 0; k < result.length; k++) {
        result[k] -= change[k] * coefficient[j] / lengths[j];
      }
    }
    return result;
  }

  /**
   * Calculate an element-wise difference.
   *
   * @param a minuend
   * @param b subtrahend
   * @return a minus b
   */
  private static double[] difference(double[] a, double[] b) {
    double[] result = new double[a.length];
    for (int i = 0; i < a.length; i++) {
      result[i] = a[i] - b[i];
    }
    return result;
  }

  /**
   * Inner product of equal-length vectors.
   *
   * @param a first operand
   * @param b second operand
   * @return inner product
   */
  private static double dot(double[] a, double[] b) {
    double sum = 0;
    for (int i = 0; i < a.length; i++) {
      sum += a[i] * b[i];
    }
    return sum;
  }
}
