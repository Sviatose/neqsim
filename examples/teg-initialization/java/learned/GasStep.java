package neqsim.process.ml.initialization;

import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import java.nio.file.*;
import java.util.*;
import org.apache.commons.math3.linear.*;

/**
 * Component-balance preconditioner on the dry portion of the vapour return.
 * A fraction f of the recovered gas is purged. A small residual is amplified by (1-f)/f
 * to estimate how much dry composition still needs to change. Water and glycol are excluded.
 * An optional map is fitted to correct coupling between components in recorded trajectories.
 */
final class GasStep {
  String processId=Fit.processId();
  double[][] map=MatrixUtils.createRealIdentityMatrix(10).getData();
  int rows;
  List<Integer> training=new ArrayList<>();
  static double dry(double[] y){
    double sum=0;for(int i=16;i<26;i++)sum+=y[i];return sum;
  }
  static double[] difference(double[] a,double[] b){
    double da=dry(a),db=dry(b);
    double[] d=new double[10];
    for(int i=0;i<10;i++)d[i]=b[i+16]/db-a[i+16]/da;
    return d;
  }
  static GasStep fit(double penalty)throws Exception{
    GasStep m=new GasStep();
    List<double[]> X=new ArrayList<>(),Y=new ArrayList<>();
    String selected=System.getProperty("fitIds");
    for(int id=0;id<24;id++){
      if(selected!=null&&!Arrays.asList(selected.split(",")).contains(String.valueOf(id)))continue;
      if(!Files.exists(folder.resolve(Survey.name(id,false))))continue;
      var run=Survey.last(id);var row=run.row();
      if(!row.failure().isEmpty()||row.index()!=id||!"cold".equals(row.mode()))continue;
      var it=run.trace();
      var ratio=row.x()[4]/row.values().get("vent.kgh");
      if(!(ratio>0&&ratio<20))continue;
      m.training.add(id);
      for(int j=2;j<it.size()-3;j++){
        var a=it.get(j-1);var b=it.get(j);
        if(!a.rigorous()||!b.rigorous())continue;
        double[] d=difference(a.state(),b.state()),e=difference(b.state(),row.state());
        double norm=Math.sqrt(Accel.dot(d,d));
        if(!(norm>1e-5&&norm<.06&&Accel.dot(e,e)<Math.pow(2*norm*ratio,2)))continue;
        for(int i=0;i<10;i++){d[i]/=norm;e[i]/=norm*ratio;}
        X.add(d);Y.add(e);
      }
    }
    if(X.size()<5)throw new IllegalStateException("missing training");
    m.rows=X.size();
    var x=MatrixUtils.createRealMatrix(X.toArray(new double[0][]));var y=MatrixUtils.createRealMatrix(Y.toArray(new double[0][]));
    var xt=x.transpose();var reg=MatrixUtils.createRealIdentityMatrix(10).scalarMultiply(penalty);
    m.map=new CholeskyDecomposition(xt.multiply(x).add(reg)).getSolver().solve(xt.multiply(y).add(reg)).getData();
    return m;
  }
  double[] suggest(Plant p,double[] before,double[] after,double strength){
    double rate=rate(p.split.getSplitStream(1));
    if(!(rate>.01*p.point[4]&&dry(before)>.05&&dry(after)>.05))return after;
    double[] d=difference(before,after);
    double ratio=strength*Math.min(p.point[4]/rate,12);
    double[] y=after.clone();double sum=0;
    for(int i=0;i<10;i++){
      double r=0;for(int j=0;j<10;j++)r+=d[j]*map[j][i];
      double newZ=after[16+i]+ratio*dry(after)*r;
      if(!Double.isFinite(newZ)||Math.abs(newZ-after[16+i])>.10)return after;
      y[16+i]=Math.max(0,newZ);sum+=y[16+i];
    }
    if(!(sum>.01))return after;
    for(int i=16;i<26;i++)y[i]*=dry(after)/sum;
    double oldMW=0,newMW=0;
    for(int i=0;i<10;i++){
      double mw=p.vap.getFluid().getComponent(names[i]).getMolarMass();
      oldMW+=mw*after[16+i];newMW+=mw*y[16+i];
    }
    double water=.018015*after[26]+.150175*after[27];
    y[15]*=(1+water/newMW)/(1+water/oldMW);
    return y;
  }
}
