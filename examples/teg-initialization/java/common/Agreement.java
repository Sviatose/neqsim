package neqsim.process.ml.initialization;

import java.util.*;
import static neqsim.process.ml.initialization.Measure.*;

/** Pilot-calibrated practical comparisons, with exact input identity and independent balance checks. */
final class Agreement {
  record Verdict(boolean accepted,String issue,int traces,double maxFraction,double maxK,double maxFlow,double maxPower,
      double waterPpm,double leanWtPoints,double ventMethanePoints,String worstKey,double worstRatio,String strict){}
  static double tolerance(String key,double ref){
    if(key.endsWith(".W"))return 40+5e-4*Math.abs(ref);
    if(key.endsWith(".kgh"))return .025+2e-5*Math.abs(ref);
    if(key.endsWith(".K"))return .05;
    if(key.endsWith(".bara"))return 1e-5;
    if(key.endsWith(".ppm"))return .1+.0005*Math.abs(ref);
    if(key.endsWith(".wt"))return .002;
    if(key.endsWith(".beta"))return .0002;
    return Math.min(.001,.00005+.01*Math.abs(ref));
  }
  static Map<String,Double> phaseAware(Map<String,Double> values){
    Map<String,Double> out=new TreeMap<>();
    for(var entry:values.entrySet()){
      String k=entry.getKey();
      if(k.endsWith(".phases"))continue;
      String[] parts=k.split("\\.");
      if(parts.length>=4){
        String p=parts[0]+"."+parts[1]+"."+parts[2]+".";
        if(values.get(p+"beta")<1e-6)continue;
        k=parts[0]+"."+parts[2]+"."+k.substring(p.length());
      }
      if(out.put(k,entry.getValue())!=null)throw new IllegalStateException("ambiguous phases "+k);
    }
    return out;
  }
  static Verdict judge(Row a,Row b){
    String reason="";
    if(!a.failure().isEmpty()||!b.failure().isEmpty())reason="solver/specification/balance "+a.failure()+" "+b.failure();
    else if(!Arrays.equals(a.x(),b.x()))reason="different inputs";
    var u=phaseAware(a.values());var v=phaseAware(b.values());
    int traces=0;
    for(var f:a.values().entrySet())if(f.getKey().endsWith(".phases")&&!Objects.equals(b.values().get(f.getKey()),f.getValue()))traces++;
    if(reason.isEmpty()&&!u.keySet().equals(v.keySet()))reason="material phase or outlet change";
    double frac=0,temp=0,flow=0,power=0,ratio=0;String key="";
    for(var e:u.entrySet()){
      String k=e.getKey();
      if(!v.containsKey(k))continue;
      double d=Math.abs(e.getValue()-v.get(k));double r=d/tolerance(k,e.getValue());
      if(r>ratio){ratio=r;key=k;}
      if(k.endsWith(".z")||k.endsWith(".x"))frac=Math.max(frac,d);
      if(k.endsWith(".K"))temp=Math.max(temp,d);
      if(k.endsWith(".kgh"))flow=Math.max(flow,d);
      if(k.endsWith(".W"))power=Math.max(power,d);
    }
    if(reason.isEmpty()&&ratio>1)reason="material difference "+key;
    double water=diff(u,v,"water.ppm"),lean=diff(u,v,"lean.wt"),methane=diff(u,v,"s7.methane.z")*100;
    return new Verdict(reason.isEmpty(),reason,traces,frac,temp,flow,power,water,lean,methane,key,ratio,compare(a,b));
  }
  static double diff(Map<String,Double> a,Map<String,Double> b,String k){
    return Math.abs(a.getOrDefault(k,0.)-b.getOrDefault(k,0.));
  }
}
