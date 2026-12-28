package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Work.*;
import java.util.*;
import java.nio.file.*;
import neqsim.process.processmodel.IterationMonitor;

/** Independent acquisition of training and validation solutions and the trajectory behind each one. */
public final class Survey {
  record Pass(double seconds,int column,boolean rigorous,double makeup,double[] state,double[] equipment){}
  record Run(Row row,List<Pass> trace,Map<String,double[]> profile){}
  static double[] equipment(Plant p){
    return new double[]{p.h1.getOutStream(0).getTemperature(),p.h1.getOutStream(1).getTemperature(),
      p.h2.getOutStream(0).getTemperature(),p.h2.getOutStream(1).getTemperature(),
      p.pre.getOutletStream().getTemperature(),p.pump.getOutletStream().getTemperature(),p.blower.getOutletStream().getTemperature(),
      p.abs.getOutletStream().getTemperature(),p.contact.getOutletStream().getTemperature(),
      p.mix.getOutletStream().getTemperature(),p.lp.getOutletStream().getTemperature()};
  }
  static Run collect(int j,double[] x,boolean retry) {
    long t=System.nanoTime();
    ArrayList<Pass> passes=new ArrayList<>();
    try{
      Plant p=new Plant(x);double make=elapsed(t);
      if(retry){
        p.vap.setFlowRate(1.06*x[4],"kg/hr");p.hot.setFlowRate(x[3],"kg/hr");p.mid.setFlowRate(x[3],"kg/hr");
        p.lean.setTemperature(x[8],"C");for(int k=0;k<4;k++)p.loops[k].setOutletStream(p.tears[k]);
      }
      p.setProfilingEnabled(true);
      var obs=IterationMonitor.attach(p);
      obs.after=()->passes.add(new Pass(elapsed(t),p.col.getLastIterationCount(),p.col.solved(),rate(p.makeup),Train.capture(p),equipment(p)));
      requireInputs(p,x);long start=System.nanoTime();p.run();double solve=elapsed(start);
      requireInputs(p,x);long check=System.nanoTime();var b=Check.balance(p);var v=read(p);
      String failure=verify(p,b,v);
      if(retry&&!failure.isEmpty() && p.loops[1].getIterations()>=99){
        p.run();requireInputs(p,x);
        solve=elapsed(start);check=System.nanoTime();b=Check.balance(p);v=read(p);failure=verify(p,b,v);
      }
      var r=new Row("cold",j,x,make,0,0,solve,elapsed(check),elapsed(t),passes.size(),p.col.getLastIterationCount(),b,v,Train.capture(p),failure);
      return new Run(r,passes,p.getExecutionProfile());
    }catch(RuntimeException ex){
      var row=new Row("cold",j,x,0,0,0,0,0,elapsed(t),passes.size(),0,new double[0],Map.of(),new double[0],ex.toString()+" "+ex.getCause());
      return new Run(row,passes,Map.of());
    }
  }
  static String name(int j,boolean retry){return String.format(Locale.ROOT,"training/%02d%s.json",j,retry?"-retry":"");}
  static Run readRun(int j,boolean retry)throws Exception{return G.fromJson(Files.readString(folder.resolve(name(j,retry))),Run.class);}
  static Run last(int j)throws Exception{return readRun(j,Files.exists(folder.resolve(name(j,true))));}
  public static void main(String[] args)throws Exception{
    var design=prepare();Files.createDirectories(folder.resolve("training"));
    long start=System.nanoTime();
    int[] order={0,3,5,7,9,11,14,16,18,22,1,2,4,6,8,10,12,13,15,17,19,20,21,23,24,25,26,27,28,29};
    for(boolean retry:new boolean[]{false,true}){
      for(int j:order){
        if(Files.exists(folder.resolve(name(j,retry))))continue;
        if(retry&&readRun(j,false).row.failure().isEmpty())continue;
        log("begin "+j+" "+retry);
        var run=collect(j,design[j],retry);
        store(name(j,retry),run);
        log("completed "+j+" "+retry+" "+run.row.cycles()+" "+run.row.total()+" "+run.row.failure());
      }
    }
    log("end "+elapsed(start));
  }
}
