package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Plant.*;
import java.util.*;
import java.io.*;
import java.nio.file.*;
import neqsim.thermo.system.SystemInterface;

/** Regression for the fixed four-return TEG pilot. No operating input is predicted. */
final class Seed {
  String schema="CPA-TEG-12/4-returns/1";
  String[] components=names.clone();
  String[] inputs={"feed.bara","feed.C","feed.kgh","lean.kgh","strip.kgh","gasHeater.C","reboiler.C","condenser.C","leanCooler.C","drum.bara"};
  String[] outputs={"Lean","Vapour","Hot","Intermediate"};
  String format="Each return: temperature K, mass rate kg/h, 12 mole fractions. Last value: condenser W. Lean rate is enforced.";
  double[] low,high,intercept,slope;
  static Seed fit(double[] left,double[] right) {
    Seed m=new Seed();
    m.low=base.clone();m.high=Train.other.clone();m.intercept=left.clone();m.slope=new double[left.length];
    for(int i=0;i<left.length;i++)m.slope[i]=right[i]-left[i];
    return m;
  }
  double[] predict(double[] x){
    if(!"CPA-TEG-12/4-returns/1".equals(schema)||!Arrays.equals(names,components)||x.length!=10)throw new IllegalArgumentException("Schema");
    double t=0;
    for(int i=0;i<x.length;i++){
      double q=(x[i]-low[i])/(high[i]-low[i]);
      if(!(q>=-1e-10&&q<=1+1e-10)||i>0&&Math.abs(q-t/i)>1e-8)throw new IllegalArgumentException("Off pilot path");
      t+=q;
    }
    t/=x.length;
    double[] y=intercept.clone();
    for(int i=0;i<y.length;i++)y[i]+=t*slope[i];
    return y;
  }
  static void apply(Plant a,double[] y){
    if(y.length!=57 || !Double.isFinite(y[56]) || y[56]>0 || Arrays.stream(y).anyMatch(v->!Double.isFinite(v)))throw new IllegalArgumentException("invalid target");
    SystemInterface[] trial=new SystemInterface[4];
    for(int j=0;j<4;j++){
      int k=j*14;
      var tear=a.tears[j];
      if(!tear.getFluid().doMultiPhaseCheck()||tear.getFluid().getNumberOfComponents()!=12)throw new IllegalStateException("different configuration");
      trial[j]=tear.getFluid().clone();
      double[] z=new double[12];
      for(int i=0;i<12;i++)z[trial[j].getComponent(names[i]).getComponentNumber()]=Math.max(0,y[k+2+i]);
      double sum=Arrays.stream(z).sum();
      if(Math.abs(sum-1)>.02 || !(y[k]>270&&y[k]<510&&y[k+1]>0))throw new IllegalArgumentException("unsafe guess");
      for(int i=0;i<12;i++)z[i]/=sum;
      trial[j].setMolarComposition(z);
      trial[j].setTemperature(y[k],"K");
      trial[j].setTotalFlowRate(j==0?a.point[3]:y[k+1],"kg/hr");
    }
    for(int j=0;j<4;j++){
      a.tears[j].setThermoSystem(trial[j]); a.loops[j].setOutletStream(a.tears[j]);
    }
    a.col.getCondenser().getEnergyStream().setDuty(y[56]);
  }
  static void change(Plant a,double[] x){
    a.point=x.clone();
    a.gas.setPressure(x[0],"bara");a.gas.setTemperature(x[1],"C");a.gas.setFlowRate(x[2],"kg/hr");
    a.lean.setPressure(x[0],"bara");a.lean.setFlowRate(x[3],"kg/hr");
    a.pump.setOutletPressure(x[0]);a.split.setFlowRates(new double[]{x[4],-1},"kg/hr");
    a.heat.setOutletTemperature(x[5]+273.15);a.col.getReboiler().setOutletTemperature(x[6]+273.15);
    a.col.getCondenser().setOutletTemperature(x[7]+273.15);a.cool.setOutletTemperature(x[8]+273.15);a.flash.setOutletPressure(x[9]);
  }
}
