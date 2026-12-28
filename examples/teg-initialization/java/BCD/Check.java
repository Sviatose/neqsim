package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Plant.*;
import java.util.*;
import java.nio.file.*;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;

/** Independent boundary checks and process measurements. */
class Check {
  static double z(StreamInterface s,String n){ return s.getFluid().getComponent(n).getz(); }
  static double kh(StreamInterface s,String n){
    var component=s.getFluid().getComponent(n);
    return component.getNumberOfmoles()*component.getMolarMass()*3600.0;
  }
  static double h(StreamInterface s){return rate(s)>1e-10?s.getFluid().getEnthalpy():0;}
  static String brief(Plant a){
    StringBuilder b=new StringBuilder();
    for(Recycle r:a.loops)b.append(String.format(Locale.ROOT,"%d %.2g/%.2g/%.2g ",r.getIterations(),r.getErrorFlow(),r.getErrorComposition(),r.getErrorTemperature()));
    return b.toString();
  }
  static void monitor(Plant a){
    Thread t=new Thread(()->{try{while(true){Thread.sleep(10000);log(brief(a)+" gas kg/h "+rate(a.vap)+" z "+Arrays.toString(a.vap.getFluid().getMolarComposition()));}}catch(Exception e){return;}});
    t.setDaemon(true);t.start();
  }
  static double[] balance(Plant a){
    StreamInterface inlet=a.sat.getOutletStream();
    double[] diff=new double[14];
    for(int i=0;i<names.length;i++){
      double total=kh(inlet,names[i])+kh(a.makeup,names[i]);
      for(StreamInterface s:a.outputs())if(rate(s)>1e-10)total-=kh(s,names[i]);
      diff[i]=total;
    }
    if(parallel)for(int i=0;i<names.length;i++)diff[i]+=kh(a.satB.getOutletStream(),names[i]);
    diff[12]=(parallel?h(a.satB.getOutletStream()):0)+h(inlet)+h(a.makeup)+a.rebDuty()+a.cool.getDuty()+a.after.getDuty()+a.pump.getPower()+a.blower.getPower()+a.heat.getDuty();
    diff[13]=(parallel?rate(a.satB.getOutletStream()):0)+rate(inlet)+rate(a.makeup);
    for(StreamInterface s:a.outputs()){diff[12]-=h(s);diff[13]-=rate(s);}
    return diff;
  }
  static void show(Plant a){
    log(a.getRunStatusJson().substring(0,Math.min(430,a.getRunStatusJson().length()))+" "+a.col.getLastSolveStatus()+" "+brief(a));
    log("balance "+Arrays.toString(balance(a))+" condenser W "+(a.preDuty()+a.condDuty())+" vent kg/h "+rate(a.split.getSplitStream(1))+" rate "+rate(a.heat.getOutletStream())+" water ppm "+1e6*z(a.product(),"water")+" dry kg/h "+rate(a.product()));
  }
  public static void main(String[] args)throws Exception{
     Plant a=new Plant(base);
     monitor(a);
     log("start");
     a.run();show(a);
     Files.writeString(Path.of("base-y.json"),G.toJson(Arrays.stream(a.tears).map(s->s.getFluid().getMolarComposition()).toList()));
  }
}
