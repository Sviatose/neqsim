package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import java.util.*;
import neqsim.process.processmodel.IterationMonitor;

public class Online extends Accel {
  Plant p;
  double[] y;
  Row ref;
  int limit;
  boolean enabled=true;
  double stopZ=Double.parseDouble(System.getProperty("stopZ","3.5e-7"));
  int n=0,applied=0;
  GasStep gasStep;
  double relax=Double.parseDouble(System.getProperty("relax","0.88"));
  int gasEnd=Integer.getInteger("gasEnd",12);
  int gasStart=Integer.getInteger("gasStart",1);
  boolean gasOnly=false;
  long start=System.nanoTime();
  Online(Plant p,double[] a,int limit,Row diagnostic) {
    super(p.point);this.p=p;ref=diagnostic;this.y=a.clone();this.limit=limit;
  }
  static boolean useMaterial=Boolean.getBoolean("material");
  void material(double[] b){
    final double make=p.makeup.getFlowRate("kg/hr"), flow=x[3]-make;
    if(!(make>=0 && flow>.95*x[3]))return;
    double mw=0;
    for(int j=0;j<12;j++)mw+=p.hot.getFluid().getComponent(names[j]).getMolarMass()*b[30+j];
    double fraction=(make/.150175)/(flow/mw+make/.150175);
    for(int j=0;j<12;j++){
      b[2+j]=(1-fraction)*b[30+j]+(j==11?fraction:0);
      b[44+j]=b[30+j];
    }
    b[29]=flow;b[43]=flow;
  }
  void step() {
    int i=n++;
    double[] a=y;
    var b=Train.capture(p);
    var d=scale(a,b);
    double norm=Math.sqrt(dot(d,d));
    double z=0;for(int k=16;k<28;k++)z+=Math.abs(a[k]-b[k]);
    double f=Math.abs(a[15]-b[15]);
    boolean ok=true;
    for(var loop:p.loops)if(!loop.solved())ok=false;
    if(ok||i>=limit||!p.col.solved()||norm<1e-8||i>=2&&z<stopZ&&norm<1e-6)enabled=false;
    if(enabled){
      double[] predicted=b.clone();
      if(useMaterial)material(predicted);
      if(gasStep!=null&&i>=gasStart&&i<gasEnd){
        double[] c=gasStep.suggest(p,a,predicted,relax);
        y=gasOnly?c:extrapolatePreconditioned(a,predicted,c,i);
      }else y=gasOnly?predicted:extrapolate(a,predicted,i);
      if(y!=predicted||useMaterial){Seed.apply(p,y);applied++;}
    }else y=b;
    double dist=ref==null?-1:Fit.discrepancy(b,ref.state());
    history.add(new Iter(i,elapsed(start),p.col.getLastIterationCount(),norm,z,f,dist,gain,a,b));
    if(!quiet)log(String.format(Locale.ROOT,"%d %.2fs col %d n %.2g z %.2g f %.2g d %.2g gain %.1f %s",i,elapsed(start),p.col.getLastIterationCount(),norm,z,f,dist,gain,enabled?"":"off"));
    start=System.nanoTime();
  }
  public static void main(String[] args)throws Exception{
    var pts=prepare();var model=Fit.load();int j=Integer.parseInt(args[0]);
    if(j>=30)throw new IllegalArgumentException("validation only");
    double[] x=pts[j];var p=new Plant(x);Row r=get(j,"cold");
    double[] y=args[1].equals("ml")?model.apply(x):args[1].equals("exact")?r.state():null;
    var m=IterationMonitor.attach(p);
    if(y!=null)Seed.apply(p,y);
    if(Boolean.getBoolean("prime")){
      p.gas.run();p.sat.run();p.inlet.run();
    }
    var acc=new Online(p,y==null?Train.capture(p):y,Integer.parseInt(args[2]),r);
    if(Boolean.getBoolean("inverses"))acc.learned=Response.fit(Double.parseDouble(System.getProperty("penalty",".02")));
    m.after=acc::step;
    p.setProfilingEnabled(true);requireInputs(p,x);
    long start=System.nanoTime();
    p.run();
    double elapsed=elapsed(start);
    requireInputs(p,x);
    double[] bal=Check.balance(p);
    var values=read(p);
    var row=new Row(tag,j,x,0,0,0,elapsed,0,elapsed,p.loops[1].getIterations(),p.col.getLastIterationCount(),bal,values,Train.capture(p),verify(p,bal,values));
    var summary=new End(tag,j,0,elapsed,0,row.cycles(),row.failure(),Agreement.judge(r,row));
    store(tag+"-iterations.json",acc.history);store(tag+"-profile.json",p.getExecutionProfile());
    store(tag+"-row.json",row);store(tag+"-summary.json",summary);
    log("done "+G.toJson(summary));
  }
}
