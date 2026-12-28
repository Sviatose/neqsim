package neqsim.process.ml.initialization;

import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import java.util.*;
import java.nio.file.*;
import org.apache.commons.math3.linear.*;
import neqsim.process.equipment.ProcessEquipmentInterface;

/** Fixed-point extrapolation in a short moving window. Only changes the initial state. */
public class Accel {
  static String tag=System.getProperty("tag");
  static int memory=Integer.getInteger("history",7);
  static double ridge=Double.parseDouble(System.getProperty("ridge","1e-7"));
  static String weighting=System.getProperty("weight","mix");
  static int delay=Integer.getInteger("delay",0);
  static boolean reduced=Boolean.getBoolean("reduced");
  static boolean quiet=Boolean.getBoolean("quiet");
  record End(String method,int index,double prep,double solve,int steps,int post,String issue,Agreement.Verdict comparison) {}
  record Iter(int i,double sec,int column,double norm,double maxZ,double flow,double distance,double gain,double[] input,double[] output) {}
  final List<Iter> history=new ArrayList<>();
  final double[] x;
  final List<double[]> out=new ArrayList<>(),resid=new ArrayList<>();
  final Map<String,Double> total=new LinkedHashMap<>();
  double gain;
  Response learned;
  double strength=Double.parseDouble(System.getProperty("response","0.9"));
  static double limit=Double.parseDouble(System.getProperty("cap","12"));
  static double fade=Double.parseDouble(System.getProperty("fade","0.16"));
  Accel(double[] point){x=point.clone();}
  double[] scale(double[] before,double[] after){
    double[] v=new double[57];
    for(int i=0;i<57;i++){
      int j=i/14;
      double unit=i==56?Math.max(1.,x[3]*50):i%14==0?100.0:i%14==1?(j==1?x[4]:x[3]):1.;
      double weight=(j==1?1.0:(weighting.equals("mix")?.2:weighting.equals("vap")?.002:1.0));
      if(weighting.equals("gas")){
        weight=j==1&&i>=16&&i<=25?1:j==1&&i>=26?.28:.012;
        if(i>=16&&i<=25)unit=Math.max(.025,before[i]);
      }
      if(weighting.equals("tolerance")){
        // Approximate the relative importance of each residual at the stopping point.
        weight=i==56?.02:i%14==1?(j==1?.012:6.0):i%14==0?.20:(j==1?1:.5);
      }
      if(weighting.equals("slow")){
        weight=j==1&&i>=16&&i<=25?1:j==1&&i>=26?.12:.04;
      }
      v[i]=(after[i]-before[i])/unit*weight;
    }
    return v;
  }
  static double dot(double[]a,double[]b){
    double r=0;for(int i=0;i<a.length;i++)r+=a[i]*b[i];return r;
  }
  static double[] difference(double[]a,double[]b){
    double[] r=a.clone();for(int i=0;i<a.length;i++)r[i]-=b[i];return r;
  }
  static double max(double[] d,int start,int stop){
    double r=0;for(int k=start;k<stop;k++)r=Math.max(r,Math.abs(d[k]));return r;
  }
  double[] extrapolate(double[] a,double[] b,int i){
    return extrapolatePreconditioned(a,b,b,i);
  }
  double[] extrapolatePreconditioned(double[] a,double[] b,double[] next,int i){
    double[] r=scale(a,b);
    if(learned!=null&&i>=delay){
      double[] guess=learned.predict(a,b,x);
      double[] change=scale(b,guess);
      double factor=strength*Math.min(1,fade/Math.max(1e-12,Math.sqrt(dot(r,r))));
      double ratio=Math.sqrt(dot(change,change)/Math.max(1e-30,dot(r,r)));
      if(ratio*factor>limit)factor=limit/ratio;
      next=b.clone();
      for(int l=0;l<57;l++)next[l]+=factor*(guess[l]-b[l]);
    }
    resid.add(r);out.add(next);gain=0;
    if(i<delay)return b;
    int m=Math.min(memory,resid.size()-1);
    if(m<1)return next==b?b:guard(b,next,r);
    double[][] diff=new double[m][];
    double[] norm=new double[m];
    for(int j=0;j<m;j++){
      int z=out.size()-1-j;
      diff[j]=difference(resid.get(z),resid.get(z-1));
      norm[j]=Math.max(1e-14,Math.sqrt(dot(diff[j],diff[j])));
    }
    double[][] g=new double[m][m];double[] d=new double[m];
    for(int j=0;j<m;j++){
      for(int k=0;k<m;k++)g[j][k]=dot(diff[j],diff[k])/norm[j]/norm[k];
      g[j][j]+=ridge;d[j]=dot(diff[j],r)/norm[j];
    }
    double[] c=new CholeskyDecomposition(MatrixUtils.createRealMatrix(g)).getSolver().solve(new ArrayRealVector(d)).toArray();
    double[] y=next.clone();
    for(int j=0;j<m;j++){
      int z=out.size()-1-j;
      double[] u=difference(out.get(z),out.get(z-1));
      for(int k=0;k<57;k++)y[k]-=u[k]*c[j]/norm[j];
    }
    return guard(b,y,r);
  }
  double[] guard(double[] b,double[] y,double[] r){
    var sc=scale(b,y);
    gain=Math.sqrt(dot(sc,sc)/Math.max(1e-30,dot(r,r)));
    if(!Double.isFinite(gain)||gain>18||y[56]>0||Math.abs(y[15]-b[15])>.4*x[4])return b;
    for(int j=0;j<4;j++){
      int k=14*j;
      if(Math.abs(y[k]-b[k])>5||y[k+1]<=0)return b;
      double sum=0;
      for(int l=k+2;l<k+14;l++){y[l]=Math.max(0,y[l]);sum+=y[l];}
      for(int l=k+2;l<k+14;l++)y[l]/=sum;
    }
    y[1]=x[3];
    return y;
  }
  void sweep(Plant p,int i){
    var id=UUID.randomUUID();
    for(var u:p.getUnitOperations()){
      if(i>0 && (u==p.gas||u==p.sat||u==p.inlet))continue;
      long t=System.nanoTime();u.run(id);total.merge(u.getName(),elapsed(t),Double::sum);
    }
  }
  int prepareModel(Plant p,double[] y,int limit,Row diagnostic) throws Exception{
    Seed.apply(p,y);
    requireInputs(p,x);
    for(int i=0;i<limit;i++){
      long t=System.nanoTime();
      double[] a=Train.capture(p);a[56]=y[56];
      sweep(p,i);
      double[] b=Train.capture(p);
      double[] d=scale(a,b);
      double norm=Math.sqrt(dot(d,d));
      double z=0;
      for(int l=16;l<28;l++)z+=Math.abs(a[l]-b[l]);
      double f=Math.abs(a[15]-b[15]);
      y=extrapolate(a,b,i);
      double dist=diagnostic==null?-1:Fit.discrepancy(b,diagnostic.state());
      history.add(new Iter(i,elapsed(t),p.col.getLastIterationCount(),norm,z,f,dist,gain,a,b));
      if(!quiet)log(String.format(Locale.ROOT,"%d %.2fs col %d n %.2g z %.2g f %.2g d %.2g gain %.1f",i,elapsed(t),p.col.getLastIterationCount(),norm,z,f,dist,gain));
      if(!p.col.solved() || norm<5e-8||z<1.1e-7&&f<1e-6&&norm<5e-7)break;
      if(i<limit-1) Seed.apply(p,y);
    }
    requireInputs(p,x);
    return history.size();
  }
  public static void main(String[] args)throws Exception{
    var pts=prepare();var model=Fit.load();
    int j=Integer.parseInt(args[0]),limit=Integer.parseInt(args[1]);
    if(j>=30)throw new IllegalArgumentException("diagnostics only on training or validation cases");
    var ref=get(j,"cold");
    double[] x=pts[j];var p=new Plant(x);
    var modeler=new Accel(x);
    long t=System.nanoTime();
    double[] y=args.length>2&&args[2].equals("exact")?ref.state():model.apply(x);
    modeler.prepareModel(p,y,limit,ref);double prep=elapsed(t);
    store(tag+"-iterations.json",modeler.history);store(tag+"-time.json",modeler.total);
    log("final "+prep);p.setProfilingEnabled(true);
    var result=solve(tag,j,x,p,null);
    End summary=new End(tag,j,prep,result.total(),modeler.history.size(),result.cycles(),result.failure(),Agreement.judge(ref,result));
    store(tag+"-summary.json",summary);store(tag+"-profile.json",p.getExecutionProfile());
    store(tag+"-row.json",result);log("done "+G.toJson(summary));
  }
}
