package neqsim.process.equipment;

import java.util.Map;
import java.util.Set;

/**
 * Opt-in numerical starts for steady-state equipment. A unit advertises only unknowns in its current calculation mode.
 * A proposal is never a specification and may be discarded by the solver.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public interface InitializableEquipment {
  /** Numerical outlet temperature, in kelvin. */
  String OUTLET_TEMPERATURE = "outletTemperatureK";
  /** Isentropic reference temperature, in kelvin. */
  String ISENTROPIC_TEMPERATURE = "isentropicTemperatureK";

  /**
   * Scope for a temporary start. Closing must only release this proposal, including when the unit was skipped.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  @FunctionalInterface
  interface Start extends AutoCloseable {
    /** Returned for an ineligible or invalid proposal. */
    Start SKIPPED = () -> {
    };

    /** Release any unused guesses without changing the solution. */
    @Override
    void close();
  }

  /**
   * Query the current mode without evaluating or modifying the unit.
   *
   * @return immutable set of allowed variable names, empty if none are available
   */
  Set<String> getInitializationVariables();

  /**
   * Offer numerical values to the solver. The caller must close the start after one synchronous run.
   *
   * @param guesses temperatures in kelvin keyed by the advertised names
   * @return temporary start or {@link Start#SKIPPED} if rejected
   */
  Start applyInitialGuess(Map<String, Double> guesses);

  /**
   * Reject incomplete, unknown or nonphysical temperature proposals before any state is changed.
   *
   * @param guesses temperatures offered for this unit
   * @return true when the proposal matches the current calculation mode
   */
  default boolean acceptsInitialGuess(Map<String, Double> guesses) {
    if (guesses == null || guesses.isEmpty() || !getInitializationVariables().equals(guesses.keySet())) {
      return false;
    }
    for (Double value : guesses.values()) {
      if (value == null || !Double.isFinite(value) || value <= 0.0) {
        return false;
      }
    }
    return true;
  }
}
