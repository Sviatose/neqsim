package neqsim.process.ml.initialization;

import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import java.util.*;
import java.nio.file.*;
import neqsim.process.equipment.FlashTemperatureStart;
import neqsim.process.processmodel.IterationMonitor;

/** Controlled experiments. Every return, accelerated or ordinary, must pass the same full check. */
public final class Race {
  record Plan(String name,Predictor model,Response inverse,String warm,boolean prime,boolean equipment,int budget,GasStep gas) {}
  record Result(Row row,List<Accel.Iter> trace,String skipped,int applied,double[] seed) {}
  static void prime(Plant p) {
    p.gas.run();p.sat.run();p.inlet.run();
    if("C".equals(System.getProperty("layout"))) {
      for(String name:List.of("Gas B","Saturator B","Inlet separator B"))p.getUnit(name).run();
    }
  }
  static void equipment(Plant p,double[] s,boolean fresh) {
    for(int i=57;i<s.length;i++)if(!(s[i]>260&&s[i]<550))return;
    if(fresh){p.h1.initializeOutletFlashes(s[57],s[58]);p.h2.initializeOutletFlashes(s[59],s[60]);}
    if(!"B".equals(System.getProperty("layout")))p.pre.initializeDutyFlash(new FlashTemperatureStart(s[61],true));
    p.pump.initializePressureFlashes(new FlashTemperatureStart(s[62]-.6,true),new FlashTemperatureStart(s[62],true));
  }
  static Result execute(Plan plan,String arm,int j,double[] x,Plant reuse){
    long begin=System.nanoTime();
    String skipped="";double[] seed=null;
    Online online=null;
    IterationMonitor m=null;
    double make=0,change=0,pred=0,run=0,checks=0;
    try{
      Plant p=reuse==null?new Plant(x):reuse;
      make=elapsed(begin);
      long t=System.nanoTime();
      double[] priorX=reuse==null?null:p.point.clone();
      double[] prior=reuse==null||plan.model==null?null:Train.capture(p);
      if(reuse!=null)Seed.change(p,x);
      requireInputs(p,x);
      change=elapsed(t);t=System.nanoTime();
      if(plan.model!=null){
        try{
          double[] full=plan.model.predict(x,priorX,prior,plan.warm);
          Seed.apply(p,Arrays.copyOf(full,57));seed=Arrays.copyOf(full,57);
          if(plan.equipment)equipment(p,full,reuse==null);
        }catch(IllegalArgumentException outside){skipped=outside.toString();}
      }
      requireInputs(p,x);
      if(plan.prime)prime(p);
      if(seed==null)seed=Train.capture(p);
      m=IterationMonitor.attach(p);
      online=new Online(p,seed,plan.budget,null);
      online.learned=plan.inverse;
      online.gasStep=plan.gas;
      online.gasOnly=plan.name.contains("_solo");
      m.after=online::step;
      pred=elapsed(t);
      long start=System.nanoTime();p.run();run=elapsed(start);
      t=System.nanoTime();
      requireInputs(p,x);
      var b=Check.balance(p);var values=read(p);var issue=verify(p,b,values);
      checks=elapsed(t);
      if(!issue.isEmpty()&&p.loops[1].getIterations()>=99) {
        online.enabled=false;
        t=System.nanoTime();p.run();run+=elapsed(t);t=System.nanoTime();
        requireInputs(p,x);
        b=Check.balance(p);values=read(p);issue=verify(p,b,values);checks+=elapsed(t);
      }
      var state=Train.capture(p);
      var row=new Row(arm,j,x,make,change,pred,run,checks,elapsed(begin),online.n,p.col.getLastIterationCount(),b,values,state,issue);
      return new Result(row,online.history,skipped,online.applied,seed);
    }catch(RuntimeException ex){
      if(ex instanceof IllegalStateException && ex.getMessage()!=null&&ex.getMessage().startsWith("changed user"))throw ex;
      String issue=ex+" "+ex.getCause();
      Row row=new Row(arm,j,x,make,change,pred,run,checks,elapsed(begin),online==null?0:online.n,0,new double[0],Map.of(),new double[0],issue);
      return new Result(row,online==null?List.of():online.history,skipped,online==null?0:online.applied,seed);
    }finally{if(m!=null)m.after=null;}
  }
  static GasStep trainedGas;
  static Plan plan(String method,List<Row> train,Response inv){
    String[] parts=method.split("_");String basis=parts[0];
    boolean basic=List.of("baseline","plain","aa").contains(basis);
    var model=basic?null:Predictor.fit(train,basis,basis.equals("physical")?.20:basis.equals("quadratic")?.50:.15);
    if(model!=null)model.check();
    String warm=method.contains("_adaptive")?"adaptive":method.contains("_local")?"local":method.contains("_keep")?"keep":method.contains("_abs")?"absolute":"delta";
    boolean accelerated=!method.contains("_once")&&!basis.equals("baseline")&&!basis.equals("plain");
    if(method.contains("_learn")&&inv==null)throw new IllegalArgumentException("missing inverse");
    if(method.contains("_dryML")&&trainedGas==null)throw new IllegalStateException("no model");
    return new Plan(method,model,method.contains("_learn")?inv:null,warm,!basis.equals("baseline")&&!method.contains("_noPrime"),method.contains("_eq"),accelerated?Integer.getInteger("budget",32):0,method.contains("_dryML")?trainedGas:method.contains("_dry")?new GasStep():null);
  }
  static String brief(Result r){
    return String.format(Locale.ROOT,"%d passes %d updates %.1fs %s %s",r.row.cycles(),r.applied,r.row.total(),r.row.failure(),r.skipped);
  }
  static void save(String file,Result r)throws Exception{
    store(file,r);log(file+" "+brief(r));
  }
  public static void main(String[] args)throws Exception{
    var scenarios=prepare();
    var train=Predictor.labels(true);
    String tag=System.getProperty("tag");Files.createDirectories(folder.resolve(tag));
    Response inv=args[1].contains("_learn")?Response.fit(.02):null;
    if(inv!=null)store(tag+"/inverse.json",inv);
    if(args[1].contains("_dryML")){
      trainedGas=GasStep.fit(3);store(tag+"/gasModel.json",trainedGas);
    }
    String[] opts=args[1].split(",");
    int k=0;
    for(String key:args[0].split(",")){
      int id=Integer.parseInt(key);if(id>=30)throw new IllegalArgumentException("no test tuning");
      for(int off=0;off<opts.length;off++){
        var method=opts[(off+k)%opts.length];var f=tag+"/"+method+"-"+key+".json";
        if(Files.exists(folder.resolve(f)))continue;
        var plan=plan(method,train,inv);log("begin "+f);
        var result=execute(plan,method,id,scenarios[id],null);
        save(f,result);
        if(!result.row.failure().isEmpty()&&result.row.cycles()==0)throw new IllegalStateException("no pass");
      }
      k++;
    }
  }
}
