package neqsim.process.ml.initialization;

import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Measure.*;

/** Frozen scenarios and resumable acquisition of independent rigorous training and validation runs. */
public final class Work {
  static final Path folder=Path.of("full");
  static final Path scenarios=folder.resolve("scenarios.json");
  static double[][] design(){
    Random rng=new Random(3210805);double[][] x=new double[40][10];x[0]=base.clone();
    for(int col=0;col<10;col++){
      List<Integer> bins=new ArrayList<>();
      for(int j=0;j<24;j++)bins.add(j);
      int center=(int)((base[col]-min[col])/(max[col]-min[col])*24);
      bins.remove(Integer.valueOf(center));Collections.shuffle(bins,rng);
      for(int j=1;j<24;j++)x[j][col]=min[col]+(max[col]-min[col])*(bins.get(j-1)+.1+.8*rng.nextDouble())/24;
      bins.clear();for(int j=0;j<11;j++)bins.add(j);
      Collections.shuffle(bins,rng);
      for(int j=0;j<11;j++){
        double v=.10+.8*(bins.get(j)+rng.nextDouble())/11;
        if(j<6)x[24+j][col]=min[col]+(max[col]-min[col])*v;
        else {
          int k=30+2*(j-6);
          x[k][col]=min[col]+(max[col]-min[col])*v;
          x[k+1][col]=x[k][col]+(max[col]-min[col])*(rng.nextDouble()-.5)*.06;
        }
      }
    }
    return x;
  }
  static void store(String file,Object data)throws IOException{
    Path tmp=folder.resolve(file+".part");
    Files.writeString(tmp,G.toJson(data));Files.move(tmp,folder.resolve(file),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
  }
  static Path path(int j,String m){return folder.resolve(String.format(Locale.ROOT,"%02d-%s.json",j,m));}
  static Row get(int j,String m)throws IOException{return G.fromJson(Files.readString(path(j,m)),Row.class);}
  static void record(Row r)throws IOException{
    store(path(r.index(),r.mode()).getFileName().toString(),r);
    log(r.mode()+" "+r.index()+" "+r.cycles()+" passes "+String.format(Locale.ROOT,"%.2fs ",r.total())+r.failure());
  }
  static double[][] prepare()throws IOException{
    Files.createDirectories(folder);
    Definition.text=Files.readString(Path.of("TEG_process.json"));
    if(!Files.exists(scenarios))store("scenarios.json",design());
    double[][] points=G.fromJson(Files.readString(scenarios),double[][].class);
    if(!Arrays.deepEquals(points,design()))throw new IllegalStateException("scenario set changed");
    return points;
  }
  static void acquire(int j,double[] point)throws IOException{
    if(Files.exists(path(j,"cold"))){
      if(!Arrays.equals(get(j,"cold").x(),point))throw new IllegalArgumentException("wrong checkpoint");
      return;
    }
    long t=System.nanoTime();
    log("start "+j);
    try{
      record(solve("cold",j,point,null,null));
    }catch(RuntimeException e){
      try(var w=Files.newBufferedWriter(folder.resolve("error-"+j+".log"))){e.printStackTrace(new PrintWriter(w));}
      record(new Row("cold",j,point,0,0,0,0,0,elapsed(t),0,0,new double[0],Map.of(),new double[0],e.toString()));
    }
  }
  public static void main(String[] args)throws Exception{
    double[][] points=prepare();
    int end=Integer.parseInt(args[0]);
    int workers=Integer.parseInt(args[1]);
    long start=System.nanoTime();
    Measure.requireInputs(new Plant(base),base);
    Measure.requireInputs(new Plant(points[1]),points[1]);
    var pool=Executors.newFixedThreadPool(workers);List<Future<?>> jobs=new ArrayList<>();
    try{
      for(int i=0;i<end;i++){
        final int j=i;
        jobs.add(pool.submit(()->{acquire(j,points[j]);return null;}));
      }
      for(var job:jobs)job.get();
    }finally{pool.shutdown();}
    log("finished "+end+" after "+elapsed(start)+" s");
  }
}
