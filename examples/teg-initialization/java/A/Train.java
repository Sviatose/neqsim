package neqsim.process.ml.initialization;
import static neqsim.process.ml.initialization.Plant.*;
import java.util.*;
import java.nio.file.*;
import java.io.*;

/** Capture the four physical recycle returns and condenser duty for comparison. */
public class Train {
  static final double[] other={53,32,168000,5250,52,118,201,101,39,4.6};
  static final double[] target={51.5,31,164000,5125,53.5,114,201.5,101.5,39.5,4.7};
  static double[] capture(Plant a){
    double[] y=new double[57]; int i=0;
    for(var s:a.tears){
      y[i++]=s.getTemperature("K");y[i++]=rate(s);
      for(String n:names)y[i++]=Check.z(s,n);
    }
    y[i]=a.col.getCondenser().getDuty();
    return y;
  }
}
