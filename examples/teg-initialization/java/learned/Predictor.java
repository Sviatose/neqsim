package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import java.util.*;
import java.nio.file.*;
import org.apache.commons.math3.linear.*;

/** Multi-output regression for the state of this flowsheet. Fits only successful cases 0 through 23. */
public final class Predictor {
  String processId=Fit.processId();
  int[] ids;
  String basis;
  double penalty;
  double[][] coeff;
  Fit nearest;
  // Learn the coefficient along the line between direct and physics-feature regressions.
  Predictor end;
  double alpha;
  String[] equipment={"HX1 shell","HX1 tube","HX2 shell","HX2 tube","preheater","pump","blower","dry gas","heated gas","lean cooler","pressure reduction"};
  static final int[] stream={19,20,21,22,16,35,29,2,30,34,23};
  static List<Row> labels(boolean original)throws Exception{
    List<Row> rows=new ArrayList<>();
    for(int j=0;j<24;j++){
      Row r;
      if(original){
        r=get(j,"cold");
        if(!r.failure().isEmpty()&&Files.exists(folder.resolve(j+"-retry.json")))
          r=G.fromJson(Files.readString(folder.resolve(j+"-retry.json")),Row.class);
      }else r=Survey.last(j).row();
      if(r.index()!=j||!"cold".equals(r.mode())||!Arrays.equals(r.x(),design()[j]))throw new IllegalStateException("data mismatch");
      if(r.failure().isEmpty())rows.add(r);
    }
    return rows;
  }
  static double[] features(double[] x,String basis){
    double[] r=Fit.features(x);
    if(basis.equals("ridge")||basis.equals("nearest"))return r;
    // Engineered variables represent inlet moisture loading, recovery-gas demand and proximity to condensation.
    double[] v=Arrays.copyOf(r,18);
    v[11]=Math.exp(.056*(x[1]-30))*x[2]/160000*50/x[0]*5000/x[3]-1;
    v[12]=x[4]/x[3]*100-1;
    v[13]=(x[9]/x[0]-.09)*12;
    v[14]=Math.exp((102-x[7])*.22)-1;
    v[15]=v[12]*r[7];
    v[16]=(50/x[0]-1)*4;
    v[17]=r[10]*v[12];
    if(basis.equals("physical"))return v;
    if(!basis.equals("quadratic"))throw new IllegalArgumentException(basis);
    int k=v.length;
    v=Arrays.copyOf(v,k+55);
    for(int j=1;j<=10;j++)for(int l=1;l<=j;l++)v[k++]=r[j]*r[l];
    return v;
  }
  static Predictor fit(List<Row> samples,String basis,double penalty){
    if(basis.startsWith("blend")){
      Predictor m=fit(samples,"ridge",.15);
      m.end=fit(samples,"physical",.2);m.alpha=Double.parseDouble(basis.substring(5))/100;
      return m;
    }
    Predictor m=new Predictor();m.basis=basis;m.penalty=penalty;
    m.ids=samples.stream().mapToInt(Row::index).toArray();
    if(basis.equals("nearest"))m.nearest=Fit.train(samples,"nearest");
    double[][] features=new double[samples.size()][],targets=new double[samples.size()][];
    int z=0;
    for(var r:samples){
      if(r.index()<0||r.index()>=24||!r.failure().isEmpty())throw new IllegalArgumentException("non-training data");
      features[z]=features(r.x(),basis);
      double[] target=Arrays.copyOf(Fit.normalized(r.state(),r.x(),false),68);
      for(int j=0;j<11;j++)target[57+j]=r.values().get("s"+stream[j]+".K")-273.15;
      targets[z++]=target;
    }
    var x=MatrixUtils.createRealMatrix(features);var y=MatrixUtils.createRealMatrix(targets);
    var xt=x.transpose();var normal=xt.multiply(x);
    for(int j=1;j<normal.getColumnDimension();j++)normal.addToEntry(j,j,penalty);
    m.coeff=new CholeskyDecomposition(normal).getSolver().solve(xt.multiply(y)).getData();
    return m;
  }
  double[] eval(double[] x){
    for(int j=0;j<10;j++)if(!(x[j]>=min[j]&&x[j]<=max[j]))throw new IllegalArgumentException("out of range");
    double[] v=features(x,basis),y=new double[68];
    for(int j=0;j<v.length;j++)for(int l=0;l<y.length;l++)y[l]+=coeff[j][l]*v[j];
    var state=Fit.normalized(y,x,true);
    if(nearest!=null)System.arraycopy(nearest.apply(x),0,state,0,57);
    for(int i=57;i<68;i++)state[i]+=273.15;
    if(end!=null){
      double[] other=end.eval(x);
      for(int j=0;j<68;j++)state[j]+=alpha*(other[j]-state[j]);
    }
    return state;
  }
  /** Predict a change from the previous verified return for short moves. */
  double[] predict(double[] x,double[] lastX,double[] lastState,String warm){
    double[] y=eval(x);
    if(lastX!=null&&lastState!=null&&!warm.equals("absolute")){
      double maxDelta=0;
      for(int i=0;i<10;i++)maxDelta=Math.max(maxDelta,Math.abs(x[i]-lastX[i])/(max[i]-min[i]));
      double[] old=eval(lastX);
      if(warm.equals("adaptive")&&maxDelta>=.09)return predict(x,null,null,"absolute");
      double w=warm.equals("delta")||warm.equals("adaptive")?1:Math.exp(-Math.pow(maxDelta/.14,2));
      if(warm.equals("keep"))w=maxDelta<.09?1:0;
      var a=Fit.normalized(y,x,false);var b=Fit.normalized(lastState,lastX,false);
      var c=Fit.normalized(old,lastX,false);
      for(int i=0;i<57;i++)a[i]+=w*(b[i]-c[i]);
      y=Fit.normalized(a,x,true);
      if(warm.equals("keep")&&w>0)System.arraycopy(lastState,0,y,0,57);
    }
    y[1]=x[3];
    for(int j=0;j<4;j++){
      int k=14*j;double sum=0;
      for(int l=k+2;l<k+14;l++){y[l]=Math.max(0,y[l]);sum+=y[l];}
      if(!(sum>.8&&sum<1.2))throw new IllegalArgumentException("bad predicted return");
      for(int l=k+2;l<k+14;l++)y[l]/=sum;
    }
    if(!(y[15]>.3*x[4]&&y[15]<8*x[4]&&y[29]>.5*x[3]&&y[29]<1.5*x[3]&&y[43]>.5*x[3]&&y[43]<1.5*x[3]&&y[56]<0))throw new IllegalArgumentException("bad rate");
    return y;
  }
  void check(){
    if(end!=null){end.check();if(!(alpha>=0&&alpha<=1))throw new IllegalStateException("weight");}
    if(!processId.equals(Fit.processId())||Arrays.stream(ids).anyMatch(i->i<0||i>=24))throw new IllegalStateException("incompatible definition");
  }
}
