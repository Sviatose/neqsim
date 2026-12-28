package neqsim.process.ml.initialization;

import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.util.function.Function;
import java.security.MessageDigest;
import org.apache.commons.math3.linear.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Work.*;

/** Predict four tears and a condenser energy feedback. The learner has no access to test responses. */
final class Fit implements Function<double[],double[]> {
  int schema=1;
  String processId;
  String[] inputNames=new Seed().inputs;
  String[] returns=new Seed().outputs;
  String[] components=names.clone();
  String outputLayout=new Seed().format;
  double[] lower=min.clone(), upper=max.clone();
  String type;
  int count;
  double[][] coefficients;
  double[][] neighbors;
  double[][] labels;
  static String processId() {
    try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Definition.text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
    catch(java.security.NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
  }
  static double[] features(double[] x){
    double[] f=new double[11];f[0]=1;
    for(int i=0;i<10;i++)f[i+1]=2*(x[i]-min[i])/(max[i]-min[i])-1;
    return f;
  }
  static double[] normalized(double[] y,double[] x,boolean inverse) {
    double[] out=y.clone();
    for(int j=0;j<4;j++){
      int k=j*14;
      double scale=j==1?x[4]:x[3], origin=273.15+(j==0?x[8]:x[6]);
      out[k]+=inverse?origin:-origin;
      out[k+1]=inverse?out[k+1]*scale:out[k+1]/scale;
    }
    // A condensing duty is negative. Its magnitude spans two orders of magnitude in training.
    out[56]=inverse?-Math.exp(out[56])*x[3]:Math.log(-out[56]/x[3]);
    return out;
  }
  static Fit train(List<Row> training, String type){
    Fit fit=new Fit();fit.type=type;fit.count=training.size();fit.processId=processId();
    double[][] features=new double[training.size()][], targets=new double[training.size()][];
    for(int i=0;i<training.size();i++){
      Row r=training.get(i);
      if(!r.failure().isEmpty()||r.index()>=24||!r.mode().equals("cold"))throw new IllegalArgumentException("training split");
      features[i]=features(r.x());targets[i]=type.equals("scaled-ridge")?normalized(r.state(),r.x(),false):r.state();
    }
    if(type.equals("nearest")){
      fit.neighbors=features;fit.labels=targets;
    }else{
      RealMatrix X=MatrixUtils.createRealMatrix(features),Y=MatrixUtils.createRealMatrix(targets);
      RealMatrix normal=X.transpose().multiply(X);
      for(int j=1;j<normal.getColumnDimension();j++)normal.addToEntry(j,j,0.15);
      fit.coefficients=new CholeskyDecomposition(normal).getSolver().solve(X.transpose().multiply(Y)).getData();
    }
    return fit;
  }
  void check(){
    if(schema!=1||!processId.equals(processId())||!Arrays.equals(names,components)||!Arrays.equals(lower,min)||!Arrays.equals(upper,max))throw new IllegalArgumentException("incompatible model");
  }
  @Override public double[] apply(double[] x){
    for(int j=0;j<10;j++)if(!(x[j]>=lower[j]&&x[j]<=upper[j]))throw new IllegalArgumentException("out of range");
    double[] f=features(x),y=new double[57];
    if(type.equals("nearest")){
      double best=Double.POSITIVE_INFINITY;
      for(int t=0;t<neighbors.length;t++){
        double dist=0;
        for(int j=1;j<11;j++)dist+=Math.pow(f[j]-neighbors[t][j],2);
        if(dist<best){best=dist;y=labels[t].clone();}
      }
    }else{
      for(int i=0;i<11;i++)for(int j=0;j<57;j++)y[j]+=f[i]*coefficients[i][j];
      if(type.equals("scaled-ridge"))y=normalized(y,x,true);
    }
    y[1]=x[3];
    for(int j=0;j<4;j++){
      int k=14*j;double sum=0;
      for(int i=k+2;i<k+14;i++){y[i]=Math.max(0,y[i]);sum+=y[i];}
      if(!(sum>0.8&&sum<1.2))throw new IllegalArgumentException("composition outside model");
      for(int i=k+2;i<k+14;i++)y[i]/=sum;
    }
    if(!(y[15]>.3*x[4] && y[15]<8*x[4] && y[29]>.5*x[3] && y[29]<1.5*x[3] && y[43]>.5*x[3] && y[43]<1.5*x[3] && y[56]<0))throw new IllegalArgumentException("inadmissible return");
    return y;
  }
  static double discrepancy(double[] a,double[] b) {
    double total=0;
    for(int j=0;j<4;j++){
      int k=14*j;
      total+=Math.abs(a[k]-b[k])/30;
      total+=Math.abs(a[k+1]-b[k+1])/b[k+1];
      for(int i=k+2;i<k+14;i++)total+=Math.abs(a[i]-b[i]);
    }
    return total+Math.abs(a[56]-b[56])/Math.max(5000,Math.abs(b[56]));
  }
  record Score(String model,int n,int id,double labelError,Double stepResidual,String failure){}
  static Score evaluate(Fit m,Row ref,boolean runStep){
    try{
      double[] y=m.apply(ref.x());double error=discrepancy(y,ref.state());
      if(!runStep)return new Score(m.type,m.count,ref.index(),error,null,"");
      Plant p=new Plant(ref.x());Seed.apply(p,y);requireInputs(p,ref.x());
      UUID id=UUID.randomUUID();
      for(var unit:p.getUnitOperations())unit.run(id);
      double residual=discrepancy(y,Train.capture(p));
      if(!Double.isFinite(residual))throw new IllegalArgumentException("non-finite pass");
      return new Score(m.type,m.count,ref.index(),error,residual,"");
    }catch(RuntimeException e){return new Score(m.type,m.count,ref.index(),10.,10.,e.toString());}
  }
  static Fit load()throws IOException{
    Fit f=G.fromJson(Files.readString(folder.resolve("TEG_initialization.json")),Fit.class);f.check();return f;
  }
  public static void main(String[] args)throws Exception{
    double[][] input=prepare();List<Row> training=new ArrayList<>(),valid=new ArrayList<>();
    for(int i=0;i<30;i++){
      Row r=get(i,"cold");
      Path recovery=folder.resolve(i+"-retry.json");
      if(!r.failure().isEmpty()&&Files.exists(recovery)){
        Row recovered=G.fromJson(Files.readString(recovery),Row.class);
        if(recovered.failure().isEmpty())r=recovered;
      }
      if(!Arrays.equals(input[i],r.x()))throw new IllegalArgumentException("different inputs");
      if(r.failure().isEmpty())(i<24?training:valid).add(r);
    }
    if(training.size()<10||valid.size()<2)throw new IllegalStateException("Insufficient verified cases");
    long begin=System.nanoTime();double best=Double.POSITIVE_INFINITY;Fit chosen=null;List<Score> scores=new ArrayList<>();
    for(String algorithm:List.of("nearest","ridge","scaled-ridge")){
      for(int n:new TreeSet<>(List.of(5,10,15,20,training.size()))){
        if(n>training.size())continue;
        Fit m=train(training.subList(0,n),algorithm);
        double total=0;
        for(Row ref:valid){
          Score s=evaluate(m,ref,n==training.size());scores.add(s);
          if(s.stepResidual()!=null)total+=s.stepResidual();
        }
        if(n==training.size()){
          log(algorithm+" mean one-pass residual "+total/valid.size());
          if(total<best){best=total;chosen=m;}
        }
        store("validation.json",scores);
      }
    }
    if(chosen==null)throw new IllegalStateException("no model");
    long start=System.nanoTime();
    chosen=train(training,chosen.type);store("TEG_initialization.json",chosen);
    double fit=elapsed(start);start=System.nanoTime();Fit restored=load();
    for(Row r:valid){
      double[] before=null,after=null;
      try{before=chosen.apply(r.x());}catch(IllegalArgumentException unavailable){/* Expected fallback. */}
      try{after=restored.apply(r.x());}catch(IllegalArgumentException unavailable){/* Compare rejection as well. */}
      if(!Arrays.equals(before,after))throw new IllegalStateException("model round trip");
    }
    double load=elapsed(start);
    store("training.json",Map.of("fitAndSaveSeconds",fit,"loadAndCheckSeconds",load,"selectionSeconds",elapsed(begin),
      "n",training.size(),"validation",valid.size(),"method",chosen.type));
    log("frozen "+chosen.type+" after "+elapsed(begin));
  }
}
