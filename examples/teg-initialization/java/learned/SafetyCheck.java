package neqsim.process.ml.initialization;

import java.util.Arrays;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Work.*;

/** Test numerical starts without running any held-out scenario. Throws if a control is changed. */
public final class SafetyCheck {
  private static void expect(boolean condition,String message){if(!condition)throw new AssertionError(message);}
  private static double maxRelativeDeviation=0;
  private static void sameControls(double[] before,double[] after) {
    for(int i=0;i<before.length;i++){
      double delta=Math.abs(before[i]-after[i])/Math.max(1,Math.abs(before[i]));
      maxRelativeDeviation=Math.max(maxRelativeDeviation,delta);
      expect(delta<=1e-13,"control "+i+" differs: "+before[i]+" vs "+after[i]);
    }
  }
  public static void main(String[] args)throws Exception{
    double[][] input=prepare();
    var m=Bench.restore("frozen.json");
    for(int id:m.cold().model().ids)expect(id<24,"training split");
    double[] initial=G.fromJson(java.nio.file.Files.readString(folder.resolve("nominal.json")),Row.class).state();
    for(int id:new int[]{25,26,27,28,29}){
      var p=new Plant(input[id]);
      double[] x=input[id].clone();
      requireInputs(p,x);
      double[] before=controls(p);
      double[] y=m.cold().model().predict(x,null,null,"absolute");
      Seed.apply(p,Arrays.copyOf(y,57));
      requireInputs(p,x);
      sameControls(before,controls(p));
      double[] candidate=Train.capture(p);
      double[] bad=Arrays.copyOf(y,57);bad[43]=-1;
      try{Seed.apply(p,bad);throw new AssertionError("unphysical value accepted");}
      catch(IllegalArgumentException ok){}
      expect(Arrays.equals(candidate,Train.capture(p)),"non-atomic invalid guess");
      double[] nearby=x.clone();nearby[0]+=.05;
      Seed.change(p,nearby);requireInputs(p,nearby);
      before=controls(p);
      double[] next=m.reuse().model().predict(nearby,x,Arrays.copyOf(y,57),m.reuse().warm());
      Seed.apply(p,Arrays.copyOf(next,57));
      Race.equipment(p,next,false);
      requireInputs(p,nearby);
      sameControls(before,controls(p));
      expect(Arrays.equals(x,input[id]),"changed design");
    }
    double[] far=m.reuse().model().predict(input[25],base,initial,"adaptive");
    expect(Arrays.equals(far,m.reuse().model().predict(input[25],null,null,"absolute")),"large change");
    for(int j=0;j<10;j++){
      double[] outside=base.clone();outside[j]=Math.nextUp(max[j]);
      try{m.cold().model().predict(outside,null,null,"absolute");throw new AssertionError("limit "+j);}
      catch(IllegalArgumentException ok){}
    }
    log("passed split, predicted returns, atomic rejection, preserved controls, warm policy and all ten input bounds. Max scaled change "+maxRelativeDeviation);
  }
}
