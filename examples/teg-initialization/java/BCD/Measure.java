package neqsim.process.ml.initialization;

import java.util.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Check.*;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.distillation.DistillationColumn;

/** Identical inspection of all four arms. */
final class Measure {
  record Row(String mode,int index,double[] x,double construction,double update,double prediction,double solve,double check,
    double total,int cycles,int lastColumnIterations,double[] balance,Map<String,Double> values,double[] state,String failure){}
  static Map<String,Double> read(Plant a){
    Map<String,Double> f=new LinkedHashMap<>();
    f.put("water.ppm",1e6*z(a.product(),"water"));
    f.put("lean.wt",100*kh(a.lean,"TEG")/rate(a.lean));
    f.put("rich.wt",100*kh(a.rich(),"TEG")/rate(a.rich()));
    f.put("vent.kgh",rate(a.split.getSplitStream(1)));
    f.put("preheat.W",a.preDuty());f.put("condenser.W",a.condDuty());f.put("reboiler.W",a.rebDuty());
    f.put("blower.W",a.blower.getPower());f.put("pump.W",a.pump.getPower());f.put("heat.W",a.heat.getDuty());
    f.put("hx1.W",a.h1.getDuty());f.put("hx2.W",a.h2.getDuty());f.put("cool.W",a.cool.getDuty());f.put("after.W",a.after.getDuty());
    List<StreamInterface> ss=new ArrayList<>(a.outputs().subList(0,8));
    Collections.addAll(ss,a.gas,a.sat.getOutletStream(),a.inlet.getGasOutStream(),a.lean,a.vap,a.hot,a.mid,a.rich(),
       a.pre.getOutletStream(),a.flash.getOutletStream(),a.drum.getWaterOutStream(),a.h1.getOutStream(0),a.h1.getOutStream(1),
       a.h2.getOutStream(0),a.h2.getOutStream(1),a.lp.getOutletStream(),a.overhead(),a.bottoms(),
       a.after.getOutletStream(),a.knock.getGasOutStream(),a.split.getSplitStream(0),a.blower.getOutletStream(),a.heat.getOutletStream(),
       a.strip.getLiquidOutStream(),a.strip.getGasOutStream(),a.makeup,a.cool.getOutletStream(),a.pump.getOutletStream());
    ss.addAll(a.extras());
    if(twin){f.put("second.reboiler.W",a.colB.getReboiler().getDuty());f.put("second.condenser.W",a.colB.getCondenser().getDuty());}
    int n=0;
    for(var s:ss){
      String p="s"+n+++".";
      f.put(p+"kgh",rate(s));
      if(rate(s)<=1e-9)continue;
      f.put(p+"K",s.getTemperature("K"));f.put(p+"bara",s.getPressure("bara"));
      for(String c:names)f.put(p+c+".z",z(s,c));
      var fluid=s.getFluid(); f.put(p+"phases",(double)fluid.getNumberOfPhases());
      for(int j=0;j<fluid.getNumberOfPhases();j++){
        var ph=fluid.getPhase(j); String key=p+j+"."+ph.getType().name()+".";
        f.put(key+"beta",ph.getBeta());
        for(String c:names)f.put(key+c+".x",ph.getComponent(c).getx());
      }
    }
    return f;
  }
  static double deviation(String k,double ref,double x){
    double tol=k.endsWith(".K")?.015:k.endsWith(".bara")?1e-5:k.endsWith(".W")?35:k.endsWith(".kgh")?.02:k.endsWith(".ppm")?.05:k.endsWith(".wt")?.002:k.endsWith(".phases")?.01:5e-5;
    return Math.abs(x-ref)/(tol+1e-6*Math.abs(ref));
  }
  static String compare(Row ref,Row cur){
    if(!Arrays.equals(ref.x,cur.x)||!ref.values.keySet().equals(cur.values.keySet()))return "changed inputs or phases";
    double worst=0;String key="";
    for(var f:ref.values.entrySet()){
      double delta=deviation(f.getKey(),f.getValue(),cur.values.get(f.getKey()));
      if(delta>worst){worst=delta;key=f.getKey();}
    }
    return worst<=1?"":"over tolerance "+key+" x"+worst;
  }
  static String verify(Plant a,double[] b,Map<String,Double> f){
    if(!a.solved()||!a.getRunStatus().isSuccess()||!a.getRunStatus().isConverged()||!a.col.solved()
      ||a.col.getLastSolveStatus()!=DistillationColumn.SolveStatus.RIGOROUS_CONVERGED||a.col.wasFeedFlashFallbackApplied())return "solver status: "+a.col.getLastSolveStatusReason();
    if(twin&&(!a.colB.solved()||a.colB.getLastSolveStatus()!=DistillationColumn.SolveStatus.RIGOROUS_CONVERGED||a.colB.wasFeedFlashFallbackApplied()))return "second column "+a.colB.getLastSolveStatusReason();
    for(var r:a.loops)if(!r.solved()||!r.isActive())return "recycle "+r.getName();
    for(double v:f.values())if(!Double.isFinite(v))return "non-finite result";
    for(int j=0;j<b.length;j++)if(!(Math.abs(b[j])<=(j==12?50:.05)))return "balance "+j+" = "+b[j];
    if(Math.abs(a.preDuty()+a.condDuty())>2)return "condenser mismatch";
    if(f.get("vent.kgh")<=0||f.get("water.ppm")>=1e6*z(a.inlet.getGasOutStream(),"water"))return "vent or dehydration";
    double[] actual={a.gas.getPressure("bara"),a.gas.getTemperature("C"),a.gasFlow(),rate(a.lean),rate(a.heat.getOutletStream()),
       a.heat.getOutletStream().getTemperature("C"),a.col.getReboiler().getOutTemperature()-273.15,a.col.getCondenser().getOutTemperature()-273.15,
       a.cool.getOutletStream().getTemperature("C"),a.flash.getOutletStream().getPressure("bara")};
    for(int j=0;j<10;j++)if(!(Math.abs(actual[j]-a.point[j])<=1e-6*Math.max(1,Math.abs(a.point[j]))))return "spec "+j+" = "+actual[j];
    return "";
  }
  static double elapsed(long start){return (System.nanoTime()-start)*1e-9;}
  static double[] controls(Plant a){
    return new double[]{a.gas.getPressure("bara"),a.gas.getTemperature("C"),a.gasFlow(),rate(a.lean),a.split.getFlowRates()[0],
      a.heat.getSpecifiedOutletTemperature()-273.15,a.col.getReboiler().getOutTemperature()-273.15,
      a.col.getCondenser().getOutTemperature()-273.15,a.cool.getSpecifiedOutletTemperature()-273.15,a.flash.getOutletPressure()};
  }
  static void requireInputs(Plant a, double[] requested){
    double[] values=controls(a);
    for(int i=0;i<requested.length;i++)if(!(Math.abs(values[i]-requested[i])<=1e-9*Math.max(1,Math.abs(requested[i]))))
      throw new IllegalStateException("changed user input "+i+" = "+values[i]+" requested "+requested[i]);
    for(int i=0;i<names.length;i++)if(!(Math.abs(z(a.gas,names[i])-dry[i])<1e-10))throw new IllegalStateException("gas composition "+names[i]);
    if(parallel){
      if(Math.abs(rate(a.gasB)-requested[2]*.45)>1e-5||Math.abs(a.gasB.getTemperature("C")-requested[1]-3)>1e-7||Math.abs(a.gasB.getPressure("bara")-requested[0])>1e-6)throw new IllegalStateException("feed B specifications");
      for(int i=0;i<names.length;i++)if(Math.abs(z(a.gasB,names[i])-dryB[i])>1e-9)throw new IllegalStateException("B composition "+names[i]);
    }
    if(twin&&(Math.abs(a.colB.getReboiler().getOutTemperature()-273.15-requested[6])>1e-6||Math.abs(a.colB.getCondenser().getOutTemperature()-273.15-requested[7])>1e-6))throw new IllegalStateException("second column setpoints");
    if(Math.abs(a.pump.getPressureSetpointBara()-requested[0])>1e-8||!a.gas.getFluid().doMultiPhaseCheck())throw new IllegalStateException("gas pressure/model");
  }
  static Row solve(String mode,int index,double[] x,Plant warm,java.util.function.Function<double[],double[]> model){
    long start=System.nanoTime();
    Plant p=warm==null?new Plant(x):warm;
    double make=elapsed(start);long t=System.nanoTime();
    if(warm!=null)Seed.change(p,x);
    requireInputs(p,x);
    double change=elapsed(t);t=System.nanoTime();
    if(model!=null)Seed.apply(p,model.apply(x));
    requireInputs(p,x);
    double predict=elapsed(t);t=System.nanoTime();
    p.run();
    requireInputs(p,x);
    double run=elapsed(t);t=System.nanoTime();
    var b=balance(p);var values=read(p);
    String error=verify(p,b,values);
    return new Row(mode,index,x,make,change,predict,run,elapsed(t),elapsed(start),p.loops[1].getIterations(),p.col.getLastIterationCount(),b,values,Train.capture(p),error);
  }
}
