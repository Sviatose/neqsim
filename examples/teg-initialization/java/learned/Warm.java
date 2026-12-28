package neqsim.process.ml.initialization;

import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Work.*;
import static neqsim.process.ml.initialization.Race.*;
import java.util.*;
import java.nio.file.*;

/** Assess alternative warm policies on validation transitions, including nearby moves. */
public final class Warm {
  static Plant origin(Row initial) {
    if(initial.index()!=0||!initial.failure().isEmpty()||!Arrays.equals(initial.x(),base))throw new IllegalArgumentException();
    var p=new Plant(base);
    Seed.apply(p,initial.state());
    requireInputs(p,base);
    p.run();requireInputs(p,base);
    var msg=verify(p,Check.balance(p),read(p));
    if(!msg.isEmpty())throw new IllegalStateException("origin: "+msg);
    return p;
  }
  static Plant fork(Plant source){
    Plant p=(Plant)source.copy();
    if(p==source||p.vap==source.vap||p.pre==source.pre||!Arrays.equals(Train.capture(p),Train.capture(source)))
      throw new IllegalStateException("shared or changed warm state");
    return p;
  }
  public static void main(String[] args)throws Exception{
    var design=prepare();var train=Predictor.labels(true);
    String tag=System.getProperty("tag");Files.createDirectories(folder.resolve(tag));
    String[] methods=args[1].split(",");
    if(args[1].contains("_dryML")){
      trainedGas=GasStep.fit(3);store(tag+"/gasModel.json",trainedGas);
    }
    Response inv=args[1].contains("_learn")?Response.fit(.02):null;
    if(inv!=null)store(tag+"/inverse.json",inv);
    var previous=origin(get(0,"cold"));
    int order=0;
    for(String key:args[0].split(",")){
      int j=Integer.parseInt(key);if(j<25||j>=30)throw new IllegalArgumentException();
      for(int move=0;move<2;move++){
        double[] x=design[j].clone();
        if(move>0)for(int i=0;i<x.length;i++)x[i]+=(i%2==0?1:-1)*.020*(max[i]-min[i]);
        String tail="-"+key+(move==0?"a":"b")+".json";
        Plant next=null;
        for(int off=0;off<methods.length;off++){
          String method=methods[(order+off)%methods.length];
          var opt=plan(method,train,inv);
          String file=tag+"/"+method+tail;
          log("begin "+file);
          var test=fork(previous);
          var r=execute(opt,method,j,x,test);
          save(file,r);
          if(method.equals("baseline")){
            if(!r.row().failure().isEmpty())throw new IllegalStateException("unverified validation condition");
            next=test;
          }
        }
        previous=Objects.requireNonNull(next);order++;
      }
    }
  }
}
