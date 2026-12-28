package neqsim.process.processmodel;
import neqsim.process.equipment.util.RecycleController;

/** Add an experimental observer to a new study process before its first run. */
public final class IterationMonitor extends RecycleController {
  private static final long serialVersionUID = 1L;
  public transient Runnable after;
  public static IterationMonitor attach(ProcessSystem process) {
    IterationMonitor monitor = new IterationMonitor();
    process.recycleController = monitor;
    return monitor;
  }
  @Override public void recordProductFlows(){
    super.recordProductFlows();
    if(after!=null)after.run();
  }
}
