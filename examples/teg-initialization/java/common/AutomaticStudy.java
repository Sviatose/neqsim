package neqsim.process.ml.initialization;

import java.util.*;
import java.nio.file.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import static neqsim.process.ml.initialization.Measure.*;
import neqsim.process.processmodel.IterationMonitor;

/** Comparison of the production opt-in and its unmodified default. Equipment fields below are for
 * measurement, operating specifications and common failure recovery only. No predictor or training. */
public final class AutomaticStudy {
  static final String[] modes={"cold","coldPR3","warm","warmPR3"};
  static final int[][] schedule={{0,1,3,2},{1,2,0,3},{2,3,1,0},{3,0,2,1}};
  static final String variant=System.getProperty("layout");
  record Pass(double sec,double[] output,int groups,int previousUpdates) {}
  record Result(Row row,List<Pass> trace,String skipped,int applied,double[] seed,int groups){}
  static String file(String m,int id){return "test/"+m+"-"+id+".json";}
  static Result load(String m,int id)throws Exception{return G.fromJson(Files.readString(folder.resolve(file(m,id))),Result.class);}
  static Result attempt(String mode,int j,double[] x,Plant warm,boolean recovery){
    long start=System.nanoTime();
    double make=0,update=0,setup=0,solve=0,check=0;
    boolean enabled=mode.endsWith("PR3");
    var trace=new ArrayList<Pass>();double[] seed=null;
    IterationMonitor monitor=null;
    int count=0;
    try{
      Plant p=warm==null?new Plant(x):warm;
      make=elapsed(start);long t=System.nanoTime();
      if(warm!=null)Seed.change(p,x);
      if(recovery){
        p.vap.setFlowRate(1.06*x[4],"kg/hr");p.hot.setFlowRate(x[3],"kg/hr");p.mid.setFlowRate(x[3],"kg/hr");
        p.lean.setTemperature(x[8],"C");for(int i=0;i<p.loops.length;i++)p.loops[i].setOutletStream(p.tears[i]);
      }
      requireInputs(p,x);update=elapsed(t);t=System.nanoTime();
      seed=Train.capture(p);
      monitor=IterationMonitor.attach(p);
      // This toggle is the sole treatment difference. No group or component lists are supplied.
      p.setUseAndersonRecycleAcceleration(enabled);
      requireInputs(p,x);
      long[] last={System.nanoTime()};
      monitor.after=()->{
        trace.add(new Pass(elapsed(last[0]),Train.capture(p),p.getLastAndersonGroups(),p.getLastAndersonUpdates()));
        last[0]=System.nanoTime();
      };
      setup=elapsed(t);t=System.nanoTime();p.run();solve=elapsed(t);
      count=p.getLastAndersonUpdates();int groups=p.getLastAndersonGroups();
      t=System.nanoTime();requireInputs(p,x);
      var b=Check.balance(p);var values=read(p);var issue=verify(p,b,values);
      check=elapsed(t);
      if(!issue.isEmpty()&&p.loops[1].getIterations()>=99){
        p.setUseAndersonRecycleAcceleration(false);
        t=System.nanoTime();p.run();solve+=elapsed(t);
        t=System.nanoTime();requireInputs(p,x);b=Check.balance(p);values=read(p);issue=verify(p,b,values);check+=elapsed(t);
      }
      if(enabled!=(groups>0)||(!enabled&&count>0))throw new AssertionError("wrong acceleration state");
      var state=Train.capture(p);
      return new Result(new Row(mode,j,x,make,update,setup,solve,check,elapsed(start),trace.size(),p.col.getLastIterationCount(),
            b,values,state,issue),trace,"",count,seed,groups);
    }catch(RuntimeException ex){
      if(ex instanceof IllegalStateException)throw ex;
      var row=new Row(mode,j,x,make,update,setup,solve,check,elapsed(start),trace.size(),0,new double[0],Map.of(),new double[0],ex+" "+ex.getCause());
      return new Result(row,trace,"",count,seed,trace.isEmpty()?0:trace.get(0).groups());
    }finally{if(monitor!=null)monitor.after=null;}
  }
  static Result charge(Result r,double extra,List<Pass> history,String message,int updates){
    var a=r.row();
    var b=new Row(a.mode(),a.index(),a.x(),a.construction(),a.update(),a.prediction(),a.solve(),a.check(),a.total()+extra,history.size(),
        a.lastColumnIterations(),a.balance(),a.values(),a.state(),a.failure());
    return new Result(b,history,message,updates,r.seed(),r.groups());
  }
  static Result measure(String m,int j,double[] x,Plant reused)throws Exception{
    var r=attempt(m,j,x,reused,false);
    if(reused==null&&r.row().failure().contains("Failed to run unit operation")){
      store("test/"+m+"-"+j+"-exception.json",r);
      var a=attempt(m,j,x,null,true);
      var both=new ArrayList<>(r.trace());both.addAll(a.trace());
      var b=charge(a,r.row().total(),both,"equipment retry: "+r.row().failure(),a.applied()+r.applied());
      return new Result(b.row(),b.trace(),b.skipped(),b.applied(),r.seed(),b.groups());
    }
    return r;
  }
  static void compare(int j)throws Exception{
    var direct=load("cold",j).row();var warm=load("warm",j).row();
    var a=load("coldPR3",j).row();var b=load("warmPR3",j).row();
    var pairs=Map.of("cold",Agreement.judge(direct,a),"warm",Agreement.judge(warm,b),
                "warm_vs_cold",Agreement.judge(direct,warm),"warmPR3_vs_cold",Agreement.judge(direct,b));
    store("test/agreement-"+j+".json",pairs);
    log("check "+j+" "+pairs.values().stream().allMatch(Agreement.Verdict::accepted));
  }
  static Plant copy(Plant p){
    var q=(Plant)p.copy();
    if(q==p||q.vap==p.vap||!Arrays.equals(Train.capture(q),Train.capture(p)))throw new AssertionError();
    return q;
  }
  public static void main(String[] args)throws Exception{
    var x=prepare();Files.createDirectories(folder.resolve("test"));int offset="ABCD".indexOf(variant);
    if(args.length>0){
      int j=Integer.parseInt(args[0]);if(j>=30)throw new IllegalArgumentException();
      var r=measure("coldPR3",j,x[j],null);store("pilot-"+j+".json",r);
      log("pilot "+j+" "+r.row().total()+" s "+r.row().cycles()+" passes "+r.applied()+" updates "+r.groups()+" groups "+r.row().failure());
      return;
    }
    log("start nominal");long start=System.nanoTime();
    var origin=new Plant(base);requireInputs(origin,base);origin.run();requireInputs(origin,base);
    var issue=verify(origin,Check.balance(origin),read(origin));if(!issue.isEmpty())throw new AssertionError(issue);
    Plant[] prior={copy(origin),copy(origin)};
    store("test/setup.json",Map.of("layout",variant,"nominalSeconds",elapsed(start),"nominalState",Train.capture(origin),
      "defaultEnabled",origin.isUseAndersonRecycleAcceleration(),"automatic",true));
    long begin=System.nanoTime();
    for(int j=30;j<40;j++){
      for(int arm:schedule[(j-30+offset)%4]){
        int i=arm%2;String m=modes[arm];boolean reuse=arm>=2;
        boolean seen=Files.exists(folder.resolve(file(m,j)));
        if(seen&&!reuse)continue;
        log("begin "+j+" "+m);
        Result result=measure(m,j,x[j],reuse?prior[i]:null);
        if(!result.row().failure().isEmpty()&&reuse&&j<39){
          long t=System.nanoTime();prior[i]=copy(origin);result=charge(result,elapsed(t),result.trace(),result.skipped(),result.applied());
        }
        if(seen){
          Row old=load(m,j).row();
          if(old.failure().isEmpty()!=result.row().failure().isEmpty()||old.failure().isEmpty()&&!Agreement.judge(old,result.row()).accepted())throw new AssertionError();
        }else store(file(m,j),result);
        Row r=result.row();
        log(String.format(Locale.ROOT,"done %d %s %.2fs %d passes %d updates %d groups %s",j,m,r.total(),r.cycles(),result.applied(),result.groups(),
            r.failure().substring(0,Math.min(120,r.failure().length()))));
      }
      compare(j);
    }
    store("test/elapsed.json",Map.of("seconds",elapsed(begin)));log("finished "+elapsed(begin));
  }
}
