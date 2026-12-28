package neqsim.process.ml.initialization;

import java.nio.file.*;
import java.util.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Work.*;
import static neqsim.process.ml.initialization.Race.*;

/** Frozen model and predeclared matched evaluation. No held-out solution is used at initialization. */
public final class Bench {
  static String[] modes={"cold","freshML","warm","warmML"};
  static int[][] order={{0,1,3,2},{1,2,0,3},{2,3,1,0},{3,0,2,1},{0,2,1,3},{3,1,2,0}};
  record Model(int version,String fingerprint,String[] inputs,double[] low,double[] high,String[] names,
    Plan cold,Plan reuse,int memory,double regularization,String weight,String order) {}
  record Setup(double train,double load,double ready,int n,int[] trainIds) {}
  static void check(Model m){
    if(m.version!=2||!Fit.processId().equals(m.fingerprint)||!Arrays.equals(m.low,min)||!Arrays.equals(m.high,max)||
        !Arrays.equals(m.names,names)||!Arrays.equals(m.inputs,new Seed().inputs))throw new IllegalStateException("model mismatch");
    for(Plan p:List.of(m.cold,m.reuse)){
      p.model().check();
      if(p.inverse()!=null&&(!m.fingerprint.equals(p.inverse().fingerprint)||Arrays.stream(p.inverse().ids).anyMatch(i->i<0||i>=24)))
        throw new IllegalStateException("response split");
      if(p.gas()!=null&&(!m.fingerprint.equals(p.gas().processId)||p.gas().training.stream().anyMatch(i->i<0||i>=24)))
        throw new IllegalStateException("gas split");
    }
  }
  static Model freeze(String cold,String warm,boolean pilot)throws Exception{
    List<Row> train=Predictor.labels(pilot);
    if(train.size()<12)throw new IllegalStateException("insufficient training");
    String methods=cold+" "+warm;
    Response inv=methods.contains("_learn")?Response.fit(.02):null;
    if(methods.contains("_dryML"))trainedGas=GasStep.fit(3);
    Model m=new Model(2,Fit.processId(),new Seed().inputs,min,max,names,plan(cold,train,inv),plan(warm,train,inv),
      Accel.memory,Accel.ridge,Accel.weighting,"Lean, vapour, hot, intermediate. Each K, kg/h, then mole fractions in names order. Condenser W and equipment starts in K.");
    check(m);return m;
  }
  static Model restore(String file)throws Exception{
    var m=G.fromJson(Files.readString(folder.resolve(file)),Model.class);check(m);
    Accel.memory=m.memory;Accel.ridge=m.regularization;Accel.weighting=m.weight;
    return m;
  }
  static void checkRoundTrip(Model before,Model after){
    for(Plan p:List.of(before.cold,before.reuse)){
      Plan q=before.cold==p?after.cold:after.reuse;
      double[] expected=p.model().predict(base,null,null,p.warm());
      double[] actual=q.model().predict(base,null,null,q.warm());
      if(!Arrays.equals(expected,actual))throw new IllegalStateException("model changed");
      try{
        double[] out=base.clone();out[1]=max[1]+1;
        q.model().predict(out,null,null,q.warm());
        throw new IllegalStateException("bounds not checked");
      }catch(IllegalArgumentException ok){}
    }
    try{
      check(new Model(2,"other",before.inputs,min,max,names,before.cold,before.reuse,6,.00002,"slow",""));
      throw new AssertionError("fingerprint not checked");
    }catch(IllegalStateException expected){}
  }
  static Result attempt(Plan opt,String mode,int j,double[] x,Plant reuse)throws Exception{
    long start=System.nanoTime();
    Result r=execute(opt,mode,j,x,reuse);
    // One deterministic fresh-start recovery for an equipment exception only, identical across fresh arms.
    // It changes numerical return guesses, never fixed controls. Count both attempts.
    Row a=r.row();
    if(reuse!=null||!a.failure().contains("Failed to run unit operation"))return r;
    long t=System.nanoTime();
    Plant backup=new Plant(x);
    backup.vap.setFlowRate(1.06*x[4],"kg/hr");backup.hot.setFlowRate(x[3],"kg/hr");backup.mid.setFlowRate(x[3],"kg/hr");
    backup.lean.setTemperature(x[8],"C");for(int k=0;k<4;k++)backup.loops[k].setOutletStream(backup.tears[k]);
    double build=elapsed(t);
    Result second=execute(plan("baseline",List.of(),null),mode,j,x,backup);
    Row b=second.row();
    double combined=elapsed(start);
    store("test/"+mode+"-"+j+"-exception.json",r);
    var both=new Row(mode,j,x,a.construction()+b.construction()+build,a.update()+b.update(),a.prediction()+b.prediction(),
      a.solve()+b.solve(),a.check()+b.check(),combined,a.cycles()+b.cycles(),b.lastColumnIterations(),b.balance(),b.values(),b.state(),b.failure());
    List<Accel.Iter> history=new ArrayList<>(r.trace());history.addAll(second.trace());
    return new Result(both,history,"equipment retry: "+a.failure(),r.applied(),r.seed());
  }
  static String file(String m,int j){return "test/"+m+"-"+j+".json";}
  static Result load(String m,int j)throws Exception{return Score.result(folder.resolve(file(m,j)));}
  static void evaluate(int j)throws Exception{
    Map<String,Agreement.Verdict> verdict=new LinkedHashMap<>();
    var reference=load("cold",j).row();
    for(String m:modes)verdict.put(m,Agreement.judge(reference,load(m,j).row()));
    store("test/agreement-"+j+".json",verdict);
    for(var e:verdict.entrySet())if(!e.getValue().accepted())log("review "+j+" "+e.getKey()+" "+e.getValue().issue());
  }
  public static void main(String[] args)throws Exception{
    var x=prepare();
    boolean replay=args.length==1 && "--saved".equals(args[0]);
    Files.createDirectories(folder.resolve("test"));
    double train=0.0;
    Model before=null;
    if(!replay){
      if(args.length!=2)throw new IllegalArgumentException("Use --saved or supply cold and warm policies");
      for(int i=0;i<30;i++)if(!Arrays.equals(Survey.last(i).row().x(),x[i]))throw new IllegalStateException("wrong inputs");
      long started=System.nanoTime();
      before=freeze(args[0],args[1],false);
      store("frozen.json",before);
      train=elapsed(started);
    }
    long t=System.nanoTime();
    Model frozen=restore("frozen.json");
    double load=elapsed(t);
    if(before!=null)checkRoundTrip(before,frozen);
    int[] ids=frozen.cold.model().ids;
    t=System.nanoTime();
    Row nominal=replay ? G.fromJson(Files.readString(folder.resolve("nominal.json")),Row.class) : Survey.last(0).row();
    var origin=Warm.origin(nominal);
    Plant standard=Warm.fork(origin),learned=Warm.fork(origin);
    var plain=plan("baseline",List.of(),null);
    store("test/setup.json",new Setup(train,load,elapsed(t),ids.length,ids));
    long start=System.nanoTime();
    for(int j=30;j<40;j++){
      int pos=j-30;
      for(int arm:order[pos<8?pos%4:pos-4]){
        String mode=modes[arm];
        boolean reuse=arm>=2,ml=arm==1||arm==3;
        String name=file(mode,j);
        boolean seen=Files.exists(folder.resolve(name));
        if(seen&&!reuse)continue;
        Plan opt=!ml?plain:reuse?frozen.reuse:frozen.cold;
        Plant source=reuse?(ml?learned:standard):null;
        log("begin "+j+" "+mode);
        Result measured=attempt(opt,mode,j,x[j],source);
        Row a=measured.row();
        if(!a.failure().isEmpty()&&reuse&&j<39){
          long reset=System.nanoTime();
          if(ml)learned=Warm.fork(origin);else standard=Warm.fork(origin);
          double seconds=elapsed(reset);
          var b=new Row(mode,j,x[j],a.construction()+seconds,a.update(),a.prediction(),a.solve(),a.check(),a.total()+seconds,
            a.cycles(),a.lastColumnIterations(),a.balance(),a.values(),a.state(),a.failure());
          measured=new Result(b,measured.trace(),measured.skipped(),measured.applied(),measured.seed());
        }
        if(seen){
          var prior=load(mode,j).row();
          if(a.failure().isEmpty()!=prior.failure().isEmpty()||a.failure().isEmpty()&&!Agreement.judge(prior,a).accepted())
            throw new IllegalStateException("non-reproducible replay");
          log("replay "+j+" "+mode);
        }else save(name,measured);
      }
      evaluate(j);log("complete "+j+" elapsed "+elapsed(start));
    }
    store("test/elapsed.json",Map.of("elapsed",elapsed(start)));
    log("complete four-way evaluation "+elapsed(start));
  }
}
