package neqsim.process.ml.initialization;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.FlashTemperatureStart;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Calculator;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Experimental, steady-state methane/water/TEG dehydration case with two countercurrent recuperators. The absorber and
 * the stripper are adiabatic equilibrium contacts. Only the numerical tear states and condenser feedback are
 * initialized. The equilibrium calculations remain the responsibility of NeqSim.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class TegProcess extends ProcessSystem {
  private static final long serialVersionUID = 1L;
  final Stream feed, lean, stripping, vapour, hot, intermediate, makeup;
  final Mixer absorption;
  final Separator absorber;
  final DistillationColumn still;
  final HeatExchanger hx1, hx2;
  final Heater preheat, cooler;
  final Separator drum, stripper;
  final Pump pump;
  final Mixer mix;
  final Recycle[] loops;
  final Stream[] tears;
  private final double[] originalReturnGuesses;
  private transient FlashTemperatureStart preheatStart;
  private transient FlashTemperatureStart idealStart;
  private transient FlashTemperatureStart actualStart;

  /**
   * Independent choices for testing the first pass and later recycle passes.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  public enum EquipmentMode {
    PROCESS_ONLY, LOCAL_REUSE, LEARNED_ONCE, LEARNED_REUSE
  }

  final ThrottlingValve letdown, lp;
  final Calculator losses;
  final Mixer contact;

  /**
   * Create a three-component SRK-CPA stream with multiphase detection.
   *
   * @param name unit tag
   * @param temperature temperature in Celsius
   * @param pressure absolute pressure in bar
   * @param rate mass rate in kg/h
   * @param gas methane mole fraction
   * @param water water mole fraction
   * @return configured stream
   */
  private static Stream stream(String name, double temperature, double pressure, double rate, double gas,
      double water) {
    SystemSrkCPAstatoil f = new SystemSrkCPAstatoil(temperature + 273.15, pressure);
    f.addComponent("methane", gas);
    f.addComponent("water", water);
    f.addComponent("TEG", Math.max(0, 1 - (gas + water)));
    f.setMixingRule(10);
    f.setMultiPhaseCheck(true);
    Stream s = new Stream(name, f);
    s.setFlowRate(rate, "kg/hr");
    return s;
  }

  /**
   * Tear a feedback connection. Use identical numerical tolerances for all start modes.
   *
   * @param name recycle tag
   * @param source rigorous upstream result
   * @param guess return stream
   * @return material recycle
   */
  private Recycle loop(String name, StreamInterface source, Stream guess) {
    Recycle r = new Recycle(name);
    r.addStream(source);
    r.setOutletStream(guess);
    r.setTemperatureTolerance(2e-4);
    r.setCompositionTolerance(5e-7);
    r.setFlowTolerance(2e-6);
    r.setPressureTolerance(1e-5);
    return r;
  }

  /**
   * Build a fresh flowsheet without solving it.
   *
   * @param point operating specifications
   */
  public TegProcess(Conditions point) {
    this(point.vector());
  }

  /**
   * Wire the train in process execution order.
   *
   * @param x independent conditions in the order given by Conditions
   */
  TegProcess(double[] x) {
    super("CPA TEG dehydration");
    double p = x[0], t = x[1], g = x[2], q = x[3], s = x[4], z = x[5], tb = x[6];
    feed = stream("Wet gas", t, p, g, 1 - z, z);
    lean = stream("Lean TEG", 40, p, q, 0, .03);
    stripping = stream("Fresh stripping gas", 110, 1.25, s, 1, 0);
    vapour = stream("Stripper return", 195, 1.25, s * 1.06, .945, .055);
    hot = stream("Hot lean", 196, 1.25, q, 0, .03);
    intermediate = stream("Partially cooled lean", 130, 1.25, q, 0, .03);
    tears = new Stream[] {lean, vapour, hot, intermediate};
    absorption = new Mixer("Absorption contact");
    absorption.addStream(feed);
    absorption.addStream(lean);
    absorber = new Separator("Equilibrium absorber", absorption.getOutletStream());
    preheat = new Heater("Rich TEG in still condenser", absorber.getLiquidOutStream());
    letdown = new ThrottlingValve("Flash valve", preheat.getOutletStream());
    letdown.setOutletPressure(4.8);
    drum = new Separator("Flash drum", letdown.getOutletStream());
    hx1 = new HeatExchanger("HEX 1", drum.getLiquidOutStream());
    hx1.setFeedStream(1, intermediate);
    hx1.setThermalEffectiveness(.40);
    hx1.setGuessOutTemperature(365.15);
    hx2 = new HeatExchanger("HEX 2", hx1.getOutStream(0));
    hx2.setFeedStream(1, hot);
    hx2.setThermalEffectiveness(.58);
    hx2.setGuessOutTemperature(413.15);
    lp = new ThrottlingValve("Still inlet", hx2.getOutStream(0));
    lp.setOutletPressure(1.23);
    still = new DistillationColumn("Regenerator", 1, true, true);
    still.addFeedStream(lp.getOutletStream(), 1);
    still.getReboiler().addStream(vapour);
    still.getReboiler().setOutletTemperature(273.15 + tb);
    still.getCondenser().setOutletTemperature(273.15 + 102);
    still.setTopPressure(1.20);
    still.setBottomPressure(1.25);
    preheat.setEnergyStream(still.getCondenser().getEnergyStream());
    contact = new Mixer("Stripping contact");
    contact.addStream(still.getLiquidOutStream());
    contact.addStream(stripping);
    stripper = new Separator("Equilibrium stripping stage", contact.getOutletStream());

    cooler = new Heater("Lean cooler", hx1.getOutStream(1));
    cooler.setOutletTemperature(313.15);
    makeup = stream("Pure TEG makeup", 40, 1.25, 0.001, 0, 0);
    losses = new Calculator("TEG makeup calculator");
    losses.addInputVariable(absorber.getGasOutStream());
    losses.addInputVariable(drum.getGasOutStream());
    losses.addInputVariable(still.getGasOutStream());
    losses.setOutputVariable(makeup);
    mix = new Mixer("Makeup mixer");
    mix.addStream(cooler.getOutletStream());
    mix.addStream(makeup);
    pump = new Pump("Lean pump", mix.getOutletStream());
    pump.setOutletPressure(p);
    pump.setIsentropicEfficiency(.75);
    loops = new Recycle[] {loop("Lean recycle", pump.getOutletStream(), lean),
        loop("Stripping gas recycle", stripper.getGasOutStream(), vapour),
        loop("Hot recycle", stripper.getLiquidOutStream(), hot),
        loop("Intermediate recycle", hx2.getOutStream(1), intermediate)};
    loops[0].setDownstreamProperty("flow rate");
    add(feed);
    add(lean);
    add(stripping);
    add(vapour);
    add(hot);
    add(intermediate);
    add(absorption);
    add(absorber);
    add(preheat);
    add(letdown);
    add(drum);
    add(hx1);
    add(hx2);
    add(lp);
    add(still);
    add(contact);
    add(stripper);
    add(cooler);
    add(losses);
    add(makeup);
    add(mix);
    add(pump);
    for (Recycle r : loops)
      add(r);
    originalReturnGuesses = currentReturnGuesses();
  }

  /**
   * Read the unsolved return streams and condenser feedback available to the preheater.
   *
   * @return temperatures, flows, compositions and the actual feedback stream duty
   */
  private double[] currentReturnGuesses() {
    double[] values = capture();
    values[20] = still.getCondenser().getEnergyStream().getDuty();
    return values;
  }

  /**
   * Preserve manually edited initial states as a group. Lean circulation is a user input that the library always reads
   * from the live stream. Pressures are never predicted.
   *
   * @return true if a caller already supplied a return or energy guess
   */
  boolean hasExplicitReturnGuesses() {
    if (originalReturnGuesses == null) {
      return true;
    }
    double[] current = currentReturnGuesses();
    for (int i = 0; i < current.length; i++) {
      if (i != 1 && Double.compare(current[i], originalReturnGuesses[i]) != 0
          && !(Math.abs(current[i] - originalReturnGuesses[i]) <= 1e-12 * Math.max(1.0, Math.abs(current[i])))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Read mass rate.
   *
   * @param s stream
   * @return kg/h
   */
  double rate(StreamInterface s) {
    return s.getFlowRate("kg/hr");
  }

  /**
   * Read enthalpy flow.
   *
   * @param s stream
   * @return W
   */
  double h(StreamInterface s) {
    return s.getFluid().getEnthalpy();
  }

  /**
   * Read bulk composition.
   *
   * @param s stream
   * @param i component index
   * @return mole fraction
   */
  double z(StreamInterface s, int i) {
    return s.getFluid().getMolarComposition()[i];
  }

  /**
   * Independent boundary audit. The condenser heats rich glycol internally and cancels.
   *
   * @return total, methane, water and TEG residuals in kg/h followed by energy residual in W
   */
  public double[] closure() {
    StreamInterface[] streams = {feed, stripping, makeup, absorber.getGasOutStream(), drum.getGasOutStream(),
        still.getGasOutStream()};
    double[] gap = {0, 0, 0, 0, still.getReboiler().getDuty() + pump.getPower() + cooler.getDuty()};
    int index = 0;
    for (StreamInterface s : streams) {
      int sign = index++ < 3 ? 1 : -1;
      gap[0] += sign * rate(s);
      for (int i = 0; i < 3; i++)
        gap[i + 1] += sign * s.getFlowRate("mol/hr") * z(s, i) * s.getFluid().getComponent(i).getMolarMass();
      gap[4] += sign * h(s);
    }
    return gap;
  }

  /**
   * Save tear temperatures in kelvin, mass rates in kg/h, mole fractions and the condenser duty in W.
   *
   * @return compact numerical targets
   */
  double[] capture() {
    double[] y = new double[21];
    int n = 0;
    for (Stream s : tears) {
      y[n++] = s.getTemperature("K");
      y[n++] = rate(s);
      for (double v : s.getFluid().getMolarComposition())
        y[n++] = v;
    }
    y[n] = still.getCondenser().getDuty();
    return y;
  }

  /**
   * Independent specifications of the example. Gas is wet methane and stripping gas is fresh methane.
   *
   * @param pressureBar absorber pressure in bara
   * @param temperatureC feed temperature in degrees Celsius
   * @param gasKgH wet gas in kg/h
   * @param glycolKgH circulating solution in kg/h
   * @param strippingKgH fresh stripping gas in kg/h
   * @param waterFraction molar water fraction in the wet gas
   * @param reboilerC reboiler specification in degrees Celsius
   * @author NeqSim contributors
   * @version 1.0
   */
  public record Conditions(double pressureBar, double temperatureC, double gasKgH, double glycolKgH,
      double strippingKgH, double waterFraction, double reboilerC) implements java.io.Serializable {
    /** Reject invalid specifications before constructing fluids. */
    public Conditions {
      if (!Double.isFinite(pressureBar + temperatureC + gasKgH + glycolKgH + strippingKgH + waterFraction + reboilerC)
          || pressureBar <= 4.8 || temperatureC <= -273.15 || gasKgH <= 0 || glycolKgH <= 0 || strippingKgH <= 0
          || waterFraction <= 0 || waterFraction >= 1 || reboilerC <= 102) {
        throw new IllegalArgumentException("Invalid TEG operating conditions");
      }
    }

    /**
     * Return independent variables in the persisted order.
     *
     * @return a new vector in engineering units
     */
    double[] vector() {
      return new double[] {pressureBar, temperatureC, gasKgH, glycolKgH, strippingKgH, waterFraction, reboilerC};
    }
  }

  /**
   * Construct the reference operating point.
   *
   * @return the reference input conditions
   */
  public static Conditions nominal() {
    return new Conditions(55, 32, 160000, 5400, 56, .0006, 202);
  }

  /**
   * Update all operating specifications in place, retaining the previously solved internal state.
   *
   * @param x new operating conditions
   */
  public void setConditions(Conditions x) {
    feed.getFluid().setMolarComposition(new double[] {1 - x.waterFraction(), x.waterFraction(), 0});
    feed.setPressure(x.pressureBar(), "bara");
    feed.setTemperature(x.temperatureC(), "C");
    feed.setFlowRate(x.gasKgH(), "kg/hr");
    lean.setPressure(x.pressureBar(), "bara");
    lean.setFlowRate(x.glycolKgH(), "kg/hr");
    pump.setOutletPressure(x.pressureBar());
    stripping.setFlowRate(x.strippingKgH(), "kg/hr");
    still.getReboiler().setOutletTemperature(273.15 + x.reboilerC());
  }

  /**
   * Read the actual feed and control values. None of these are degrees of freedom of the predictor.
   *
   * @return current operating point
   */
  public Conditions conditions() {
    return new Conditions(feed.getPressure("bara"), feed.getTemperature("C"), rate(feed), rate(lean), rate(stripping),
        z(feed, 1), still.getReboiler().getOutTemperature() - 273.15);
  }

  /**
   * Solve and record the first example of a new library.
   *
   * @return one accepted example, suitable for a nearest-case start
   */
  public TegStartLibrary learn() {
    TegStartLibrary library = new TegStartLibrary();
    learn(library);
    return library;
  }

  /**
   * Solve the current point with the native solver and append it only after physical validation.
   *
   * @param library existing library for this equipment configuration
   */
  public void learn(TegStartLibrary library) {
    String key = configuration();
    library.requireCompatible(key);
    double[] x = conditions().vector();
    run();
    verify();
    library.add(key, x, capture());
  }

  /**
   * Apply a supported start to a new process. Always follow with run and verify, or use solveWith.
   *
   * @param library previously validated examples
   * @return how the starting point was selected
   */
  public TegStartLibrary.Start initializeFrom(TegStartLibrary library) {
    return library.initialize(this, false);
  }

  /**
   * Collect a verified example with the original 21 values and five additional equipment temperatures.
   *
   * @param library bank of extended examples
   */
  public void learnWithEquipment(TegStartLibrary library) {
    String key = configuration();
    library.requireCompatible(key);
    if (library.size() > 0 && !library.hasEquipmentStarts()) {
      throw new IllegalArgumentException("Choose an extended bank before learning equipment temperatures");
    }
    double[] x = conditions().vector();
    run();
    verify();
    library.add(key, x, captureEquipment(capture()));
  }

  /**
   * Append only independent temperatures. Lean and intermediate returns already contain two outlets.
   *
   * @param returns validated recycle and condenser state
   * @return combined target in original order followed by kelvin temperatures
   */
  double[] captureEquipment(double[] returns) {
    double[] y = Arrays.copyOf(returns, 26);
    y[21] = preheat.getOutletStream().getTemperature("K");
    y[22] = hx1.getOutStream(0).getTemperature("K");
    y[23] = hx1.getOutStream(1).getTemperature("K");
    y[24] = hx2.getOutStream(0).getTemperature("K");
    y[25] = pump.getIsentropicReferenceTemperature();
    return y;
  }

  /**
   * Apply process and equipment starts together. Old banks still supply their original process guesses.
   *
   * @param library saved examples
   * @param mode numerical initialization policy
   * @return process initialization actually applied
   */
  public TegStartLibrary.Start initializeFrom(TegStartLibrary library, EquipmentMode mode) {
    return library.initialize(this, false, mode);
  }

  /**
   * Set disposable solver guesses without specifying outlet states.
   *
   * @param mode requested reuse policy
   * @param y validated target vector
   */
  void initializeEquipment(EquipmentMode mode, double[] y) {
    boolean seed = y.length == 26 && (mode == EquipmentMode.LEARNED_ONCE || mode == EquipmentMode.LEARNED_REUSE);
    boolean reuse = mode == EquipmentMode.LOCAL_REUSE || mode == EquipmentMode.LEARNED_REUSE;
    if (seed) {
      if (!hx1.getInitializationVariables().isEmpty()) {
        hx1.initializeOutletFlashes(y[22], y[23]);
      }
      if (!hx2.getInitializationVariables().isEmpty()) {
        hx2.initializeOutletFlashes(y[24], y[15]);
      }
    }
    if (!seed && !reuse) {
      return;
    }
    // Reuse policies also respect an explicit numerical start supplied by the caller.
    if (!preheat.getInitializationVariables().isEmpty()) {
      preheatStart = new FlashTemperatureStart(seed ? y[21] : Double.NaN, reuse);
      preheat.initializeDutyFlash(preheatStart);
    }
    if (!pump.getInitializationVariables().isEmpty()) {
      idealStart = new FlashTemperatureStart(seed ? y[25] : Double.NaN, reuse);
      actualStart = new FlashTemperatureStart(seed ? y[0] : Double.NaN, reuse);
      pump.initializePressureFlashes(idealStart, actualStart);
    }
  }

  /**
   * Count accepted preheater, ideal pump and actual pump starts.
   *
   * @return per-flash counts in execution order
   */
  public int[] acceptedEquipmentStarts() {
    return new int[] {preheatStart == null ? 0 : preheatStart.accepted(),
        idealStart == null ? 0 : idealStart.accepted(), actualStart == null ? 0 : actualStart.accepted()};
  }

  /**
   * Perform a complete solve on a new instance. A rejected learned solve is retried from scratch. The fresh instance
   * returned on fallback must be used in place of the rejected trial.
   *
   * @param x requested conditions
   * @param library saved examples
   * @return the accepted process and the start actually used
   */
  public static Solution solveWith(Conditions x, TegStartLibrary library) {
    return solveWith(x, library, EquipmentMode.PROCESS_ONLY);
  }

  /**
   * Try a learned process start with optional equipment temperatures. Retry a rejected trial on a fresh plant.
   *
   * @param x requested operating conditions
   * @param library validated examples
   * @param mode requested equipment initialization
   * @return accepted solution and actual process initialization
   */
  public static Solution solveWith(Conditions x, TegStartLibrary library, EquipmentMode mode) {
    TegProcess trial = new TegProcess(x);
    java.util.Objects.requireNonNull(library);
    java.util.Objects.requireNonNull(mode);
    TegStartLibrary.Start start = null;
    try {
      start = trial.initializeFrom(library, mode);
      trial.run();
      trial.verify();
      return new Solution(trial, start);
    } catch (RuntimeException rejected) {
      if (Thread.currentThread().isInterrupted() || (start != null && !start.seeded()))
        throw rejected;
      TegProcess fresh = new TegProcess(x);
      try {
        fresh.run();
        fresh.verify();
        return new Solution(fresh, TegStartLibrary.Start.RETRIED_COLD);
      } catch (RuntimeException failure) {
        failure.addSuppressed(rejected);
        throw failure;
      }
    }
  }

  /**
   * Validated solve including fallback information.
   *
   * @param process accepted process
   * @param start initialization actually used
   * @author NeqSim contributors
   * @version 1.0
   */
  public record Solution(TegProcess process, TegStartLibrary.Start start) {
  }

  /**
   * Validate process and column status, tear residuals and independent boundary balances.
   *
   * @throws IllegalStateException when this solve is unsuitable for training or reporting
   */
  public void verify() {
    if (!solved() || !getRunStatus().isSuccess() || !getRunStatus().isConverged() || !still.solved()
        || still.getLastSolveStatus() != DistillationColumn.SolveStatus.RIGOROUS_CONVERGED
        || still.wasFeedFlashFallbackApplied())
      throw new IllegalStateException(
          "Unaccepted solve: " + getRunStatusJson() + " " + still.getLastSolveStatusReason());
    for (Recycle r : loops) {
      if (!r.solved() || !r.isActive() || !getCalculationIdentifier().equals(r.getCalculationIdentifier())
          || !(r.getErrorComposition() <= r.getCompositionTolerance()
              && r.getErrorTemperature() <= r.getTemperatureTolerance()
              && r.getErrorPressure() <= r.getPressureTolerance() && r.getErrorFlow() <= r.getFlowTolerance())) {
        throw new IllegalStateException("Unconfirmed recycle " + r.getName());
      }
    }
    for (StreamInterface stream : observed()) {
      if (!stream.getFluid().doMultiPhaseCheck() || !(rate(stream) > 0) || !Double.isFinite(h(stream))
          || !Double.isFinite(stream.getTemperature()) || !(stream.getPressure() > 0)) {
        throw new IllegalStateException("Invalid state: " + stream.getName());
      }
      double sum = 0;
      for (double c : stream.getFluid().getMolarComposition()) {
        if (!(c >= 0 && c <= 1.000000001))
          throw new IllegalStateException("Invalid composition");
        sum += c;
      }
      if (Math.abs(1 - sum) > 1e-8)
        throw new IllegalStateException("Unnormalized composition");
    }
    double[] b = closure();
    for (int i = 0; i < b.length; i++) {
      if (!(Math.abs(b[i]) <= (i == 4 ? 50.0 : 0.05)))
        throw new IllegalStateException("Boundary balance: " + Arrays.toString(b));
    }
    if (!(preheat.getDuty() > 0 && Math.abs(preheat.getDuty() + still.getCondenser().getDuty()) < 1.0
        && still.getReboiler().getDuty() > 0 && z(absorber.getGasOutStream(), 1) < z(feed, 1)
        && Math.abs(rate(lean) - rate(pump.getOutletStream())) < 0.05))
      throw new IllegalStateException("Invalid duty or lean flow");
    for (HeatExchanger hx : List.of(hx1, hx2)) {
      double cold = h(hx.getOutStream(0)) - h(hx.getInStream(0));
      double hotDuty = h(hx.getInStream(1)) - h(hx.getOutStream(1));
      if (!(cold > 0 && Math.abs(cold - hotDuty) < 2))
        throw new IllegalStateException("Heat balance: " + hx.getName());
    }
  }

  /**
   * Observe all products, tear states, internal contact stages and exchanger outlets in a fixed order.
   *
   * @return current streams
   */
  StreamInterface[] observed() {
    return new StreamInterface[] {feed, lean, stripping, vapour, hot, intermediate, makeup,
        absorption.getOutletStream(), absorber.getGasOutStream(), absorber.getLiquidOutStream(),
        preheat.getOutletStream(), letdown.getOutletStream(), drum.getGasOutStream(), drum.getLiquidOutStream(),
        hx1.getOutStream(0), hx1.getOutStream(1), hx2.getOutStream(0), hx2.getOutStream(1), lp.getOutletStream(),
        still.getGasOutStream(), still.getLiquidOutStream(), contact.getOutletStream(), stripper.getGasOutStream(),
        stripper.getLiquidOutStream(), cooler.getOutletStream(), mix.getOutletStream(), pump.getOutletStream()};
  }

  /**
   * Identify this process from its equipment, wiring and non-varying model choices, independently of object addresses.
   *
   * @return versioned structure key with stream connections numbered in encounter order
   */
  String configuration() {
    Map<StreamInterface, Integer> ids = new IdentityHashMap<>();
    StringBuilder key = new StringBuilder("teg-cpa-1");
    for (ProcessEquipmentInterface unit : getUnitOperations()) {
      key.append('|').append(unit.getClass().getName()).append(':').append(unit.getName());
      if (unit instanceof StreamInterface source)
        ids.computeIfAbsent(source, k -> ids.size());
      List<StreamInterface> inputs = unit.getInletStreams();
      // The column registers direct tray feeds lazily during its first solve.
      if (unit == still && inputs.stream().noneMatch(s -> s == vapour)
          && still.getReboiler().getInletStreams().stream().anyMatch(s -> s == vapour)) {
        inputs = new ArrayList<>(inputs);
        inputs.add(vapour);
      }
      for (List<StreamInterface> ports : List.of(inputs, unit.getOutletStreams())) {
        key.append('/');
        for (StreamInterface port : ports)
          key.append(ids.computeIfAbsent(port, k -> ids.size())).append(',');
      }
      if (unit instanceof HeatExchanger hx)
        key.append(hx.getUAvalue()).append(':').append(hx.getThermalEffectiveness());
    }
    for (Stream s : List.of(feed, lean, hot, intermediate, vapour, stripping, makeup)) {
      key.append('|').append(s.getFluid().getClass().getName()).append(':').append(s.getFluid().getMixingRuleName())
          .append(Arrays.toString(s.getFluid().getComponentNames())).append(s.getFluid().doMultiPhaseCheck());
    }
    return key.append('|').append(still.getNumberOfTrays()).append(':').append(still.getSolverType()).append(':')
        .append(still.getTopPressure()).append(':').append(still.getBottomPressure()).append(':')
        .append(still.getCondenser().getOutTemperature()).append(':').append(cooler.getSpecifiedOutletTemperature())
        .append(':').append(letdown.getOutletPressure()).append(':').append(lp.getOutletPressure()).append(':')
        .append(pump.getIsentropicEfficiency()).append(':').append(stripping.getTemperature()).append(':')
        .append(stripping.getPressure()).append(':')
        .append(preheat.getEnergyStream() == still.getCondenser().getEnergyStream()).toString();
  }
}
