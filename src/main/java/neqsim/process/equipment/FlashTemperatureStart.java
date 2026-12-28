package neqsim.process.equipment;

import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Optional temperature guess for a steady caloric flash. A rejected trial leaves its input unchanged.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class FlashTemperatureStart {
  private double kelvin;
  private final boolean remember;
  private int accepted;

  /**
   * Set a first-pass guess or begin without a guess.
   *
   * @param kelvin temperature in K or NaN for the usual first pass
   * @param remember use the latest accepted temperature on subsequent passes
   */
  public FlashTemperatureStart(double kelvin, boolean remember) {
    if (!Double.isNaN(kelvin) && (!Double.isFinite(kelvin) || kelvin <= 0)) {
      throw new IllegalArgumentException("Expected a positive temperature in K");
    }
    this.kelvin = kelvin;
    this.remember = remember;
  }

  /**
   * Count accepted guesses for diagnostics.
   *
   * @return number of flashes completed with a validated guess
   */
  public int accepted() {
    return accepted;
  }

  /**
   * Solve with the same pressure and energy or entropy constraint as the ordinary flash.
   *
   * @param input current fluid at the outlet pressure
   * @param target enthalpy or entropy flow in the native units
   * @param entropy true for PS, false for PH
   * @return converged fluid
   */
  public SystemInterface solve(SystemInterface input, double target, boolean entropy) {
    SystemInterface trial = trySolve(input, target, entropy);
    if (trial != null) {
      return trial;
    }
    flash(input, target, entropy);
    if (remember && input.getNumberOfPhases() == 1) {
      kelvin = input.getTemperature();
    }
    return input;
  }

  /**
   * Attempt only the isolated trial, allowing equipment with specialized recovery to retain its normal fallback.
   *
   * @param input untouched fluid at the outlet pressure
   * @param target required enthalpy or entropy flow
   * @param entropy true for PS, false for PH
   * @return validated trial, or null if the ordinary equipment solver should run
   */
  public SystemInterface trySolve(SystemInterface input, double target, boolean entropy) {
    double guess = kelvin;
    kelvin = Double.NaN;
    if (input.getNumberOfPhases() == 1 && Math.abs(input.getTemperature() - guess) < 15 && Double.isFinite(target)) {
      try {
        SystemInterface trial = input.clone();
        trial.setTemperature(guess);
        flash(trial, target, entropy);
        double result = entropy ? trial.getEntropy() : trial.getEnthalpy();
        if (trial.getNumberOfPhases() == 1 && trial.getPhase(0).getType() == input.getPhase(0).getType()
            && Math.abs(trial.getTemperature() - guess) < 15
            && Math.abs(result - target) <= 1e-9 * Math.max(1, Math.abs(target))) {
          accepted++;
          if (remember) {
            kelvin = trial.getTemperature();
          }
          return trial;
        }
      } catch (RuntimeException rejected) {
        if (Thread.currentThread().isInterrupted()) {
          throw rejected;
        }
      }
    }
    return null;
  }

  /**
   * Run the normal solver without adjusting tolerances.
   *
   * @param fluid current fluid
   * @param target requested extensive value
   * @param entropy select PS instead of PH
   */
  private static void flash(SystemInterface fluid, double target, boolean entropy) {
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    if (entropy) {
      ops.PSflash(target);
    } else {
      ops.PHflash(target, 0);
    }
  }
}
