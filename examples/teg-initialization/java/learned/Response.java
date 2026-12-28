package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import static neqsim.process.ml.initialization.Measure.*;
import java.util.*;
import java.nio.file.*;
import org.apache.commons.math3.linear.*;

/**
 * Fit an inverse recycle response to pairs of consecutive iterates of successful training solves.
 * The target is the change from the later iterate to the final internal state. The ridge model
 * has no intercept, so a zero physical residual cannot generate a change to a converged solution.
 */
public final class Response {
  String fingerprint=Fit.processId();
  int[] ids;
  int rows;
  double regularization;
  double[][] coefficients;
  static double[] scales(double[] x){
    double[] d=new double[57];
    for(int j=0;j<4;j++){
      int i=j*14;d[i]=(j==0?1:10);d[i+1]=j==1?x[4]:x[3]*.03;
      for(int l=0;l<12;l++)d[i+2+l]=j==1?.1:.025;
    }
    d[56]=x[3]*10;
    return d;
  }
  static Response fit(double ridge)throws Exception{
    List<Integer> ids=new ArrayList<>();
    List<double[]> X=new ArrayList<>(),Y=new ArrayList<>();
    String selected=System.getProperty("fitIds");
    for(int id=0;id<24;id++){
      if(selected!=null&&!Arrays.asList(selected.split(",")).contains(String.valueOf(id)))continue;
      if(!Files.exists(folder.resolve(Survey.name(id,false))))continue;
      var run=Survey.last(id);var row=run.row();
      if(!row.failure().isEmpty()||row.index()!=id||!"cold".equals(row.mode())||run.trace().size()<6)continue;
      ids.add(id);
      double[] s=scales(row.x());
      var iter=run.trace();
      for(int j=2;j<iter.size()-2;j++){
        var previous=iter.get(j-1);var current=iter.get(j);
        if(!previous.rigorous()||!current.rigorous())continue;
        double[] a=previous.state(),b=current.state();
        double[] delta=new double[57],goal=new double[57];
        double energy=0,target=0;
        for(int i=0;i<57;i++){
          delta[i]=(b[i]-a[i])/s[i];goal[i]=(row.state()[i]-b[i])/s[i];
          energy+=delta[i]*delta[i];target+=goal[i]*goal[i];
        }
        double norm=Math.sqrt(energy);
        if(norm<5e-6||norm>1.5||target>energy*1500)continue;
        for(int i=0;i<57;i++){delta[i]/=norm;goal[i]/=norm;}
        X.add(delta);Y.add(goal);
      }
    }
    if(ids.isEmpty()||X.size()<5)throw new IllegalStateException("missing training records");
    Response r=new Response();r.ids=ids.stream().mapToInt(t->t).toArray();
    r.rows=X.size();r.regularization=ridge;
    var x=MatrixUtils.createRealMatrix(X.toArray(new double[0][]));var y=MatrixUtils.createRealMatrix(Y.toArray(new double[0][]));
    RealMatrix xt=x.transpose(),gram=xt.multiply(x);
    for(int i=0;i<57;i++)gram.addToEntry(i,i,ridge);
    r.coefficients=new CholeskyDecomposition(gram).getSolver().solve(xt.multiply(y)).getData();
    return r;
  }
  static Response load(String file)throws Exception{
    Response r=G.fromJson(Files.readString(folder.resolve(file)),Response.class);
    if(!r.fingerprint.equals(Fit.processId())||Arrays.stream(r.ids).anyMatch(i->i<0||i>=24))throw new IllegalStateException("wrong training split or model");
    return r;
  }
  double[] predict(double[] a,double[] b,double[] spec){
    var s=scales(spec);double[] out=b.clone();
    for(int j=0;j<57;j++){
      double d=(b[j]-a[j])/s[j];
      for(int k=0;k<57;k++)out[k]+=s[k]*d*coefficients[j][k];
    }
    return out;
  }
  public static void main(String[] args)throws Exception{
    prepare();Response m=fit(Double.parseDouble(args[0]));store(args[1],m);
    log("fitted "+m.rows+" snapshots "+Arrays.toString(m.ids));
  }
}
