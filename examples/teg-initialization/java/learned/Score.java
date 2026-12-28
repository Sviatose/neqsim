package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Plant.*;
import static neqsim.process.ml.initialization.Measure.*;
import static neqsim.process.ml.initialization.Work.*;
import java.nio.file.*;
import java.util.*;

/** Validation only. Run separately from the evaluator. */
public class Score {
  record ScoreRow(String series,String policy,String key,double seconds,int passes,int updates,
    double stateError,double residualOne,double residualThree,String skipped,Agreement.Verdict check) {}
  static Race.Result result(Path file)throws Exception{
    return G.fromJson(Files.readString(file),Race.Result.class);
  }
  static double residual(Race.Result r,int n){
    if(r.trace().isEmpty())return 999;
    var iter=r.trace().get(Math.min(r.trace().size(),n)-1);
    return Fit.discrepancy(iter.input(),iter.output());
  }
  public static void main(String[] args)throws Exception{
    prepare();
    List<ScoreRow> all=new ArrayList<>();
    for(String series:args){
      Path dir=folder.resolve(series);
      if(!Files.exists(dir))continue;
      for(Path f:Files.list(dir).sorted().toList()){
        String file=f.getFileName().toString();
        if(!file.matches(".+-2[5-9][ab]?.json"))continue;
        String key=file.split("-")[1].replace(".json","");
        var r=result(f);var row=r.row();
        if(row.index()<25||row.index()>=30)throw new IllegalArgumentException();
        var ref=key.length()==3?dir.resolve("baseline-"+key+".json"):null;
        if(ref!=null&&!Files.exists(ref))continue;
        var target=ref==null?get(row.index(),"cold"):result(ref).row();
        if(!Arrays.equals(row.x(),target.x()))throw new IllegalArgumentException("different validation inputs");
        double loss=r.seed()==null?999:Fit.discrepancy(r.seed(),target.state());
        all.add(new ScoreRow(series,row.mode(),key,row.total(),row.cycles(),r.applied(),loss,residual(r,1),residual(r,3),
          r.skipped(),Agreement.judge(target,row)));
      }
    }
    store("scores.json",all);
  }
}
