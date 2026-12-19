## Why

A change in one train can force all recycle loops to iterate. In a 77-unit gas plant, changing the injection/export split triggered 35 recycle calls even though only the two downstream trains needed further work. This change reduced that count to **17** and cut median time per converged solve by **19.3%**.

## What changed

`ProcessSystem.runHybrid` uses the existing strongly connected components (SCCs) of the directed process graph. Two trains can share a feed and an export mixer without feeding back into each other. A downstream loop must keep iterating while its suppliers can still change.

Every solve still runs the first physical pass. A previously converged single-recycle loop can skip subsequent passes only when its inputs are stable, the normal convergence checks pass and each of its four residuals is at most `1e-12` in its own units. The decision expires at the end of that solve. Coordinated or adaptive acceleration, mixed priorities and unsupported dependencies retain the existing behavior.

Thermodynamics, splitter logic, convergence tolerances and public APIs are unchanged. The [recycle guide](https://github.com/Sviatose/neqsim/blob/3af6b4978cc1244aaca7c72157339298e4ced9e0/docs/process/equipment/util/recycles.md#repeated-hybrid-solves-with-shared-feeds) documents the new behavior.

## Regression tests

[HybridSccReuseTest](https://github.com/Sviatose/neqsim/blob/3af6b4978cc1244aaca7c72157339298e4ced9e0/src/test/java/neqsim/process/processmodel/HybridSccReuseTest.java) builds three trains with a shared feed and export mixer. The five cases cover a local change, a shared feed change that reopens every loop, a dependent fourth loop, reversed equipment order and coordinated acceleration. They check convergence, flow, pressure, temperature, composition and equipment calls without timing assertions.

Two cases failed on the original scheduler. An unaffected recycle ran **7 times** after a local change and **10 times** in the downstream-loop case. It now runs **once** in each case. All five pass on this branch.

```sh
./mvnw -Dtest=HybridSccReuseTest test
```

**132 focused tests passed** on `3af6b4978c` (118 via Maven and 14 nested recycle-controller tests via JUnit). The full suite was not run locally. Spotless and the blocking Checkstyle, PMD and SpotBugs rules passed locally. These checks used Temurin 25.0.5.1 and 17.0.8, which differ from the exact CI builds.

## Time per converged solve

The synthetic SRK plant has three inlet separators and recompressors, second- and third-stage separation, gas recovery, a common header and two-stage injection and export trains with coolers and scrubbers. It contains 77 units, nine compressors and five recycles.

| Change between solves | Original median | SCC median | Time saved | Faster pairs |
| --- | ---: | ---: | ---: | ---: |
| Injection share of header gas, 40% ↔ 43% | 98.57 ms | 79.53 ms | **19.3%** | 23/24 |
| Injection recycle fraction, 12% ↔ 15% | 84.59 ms | 59.63 ms | **29.5%** | 24/24 |
| Makeup gas at inlet 1, 3,000 ↔ 3,300 kg/h | 93.65 ms | 86.39 ms | 7.7% | 17/24 |
| Shared feed, 60,000 ↔ 61,200 kg/h | 113.16 ms | 110.47 ms | 2.4% | 11/24 |
| No input change | 25.31 ms | 25.21 ms | 0.4% | 12/24 |
| Smaller 17-unit control, local gas change | 6.01 ms | 3.22 ms | 46.5% | 23/24 |
| Smaller control, shared feed change | 7.14 ms | 6.92 ms | 3.1% | 14/24 |

A separate profile of the gas split change showed **353 → 215 total equipment calls**. Both schedulers ran the compressors 31 times. Shared-feed changes and unchanged runs showed no consistent benefit.

**Correctness.** At matching gas splits, all **14,742** recorded value comparisons matched exactly (81 pairs × 182 values, including setup runs across both original experiments). Checks include product flows, temperatures, pressures, component rates, compressor power, cooler duty and recycle state. The study also checks convergence and mass, component and energy balances.

**Repeat on this commit.** With static analysis running, the script below measured 114.27 → 93.94 ms for the gas split change (17.8% less time, 22/24 pairs faster) and 95.20 → 66.50 ms for the injection recycle change (30.1% less, 23/24 pairs faster). All 6,734 comparisons in each of these two cases matched exactly again.

<details>
<summary>Measurement method and independent comparison</summary>

Two process instances ran in a warmed JVM, alternating execution order with only the scheduling decision switched off or on in a temporary build. Each scenario used one initial solve, 12 warm-ups and 24 timed pairs. The table reports median wall time for `ProcessSystem.run(UUID)` alone. Savings use the unrounded medians. Setup, input changes, profiling and validation were outside the timer. The machine ran Windows on a Ryzen 5 5600H with Oracle JDK 18.0.2, four JVM processors and a 192–640 MiB heap.

The independent comparison used four pairs of separate JVMs, reversing order between pairs. Each scenario had six warm-ups and ten timed solves per JVM. For the gas split change the median of JVM medians fell from 126.87 to 98.04 ms (22.7% less time, 4/4 pairs faster). Across all seven scenarios the separate builds matched exactly on 41,976 values. Of 35,298 comparisons in the alternating experiment, the largest absolute difference was about 5.12 × 10⁻⁹, within the preset tolerances. These measurements apply to the fixtures and settings above.

The original study used `f05e4655ee`. Its Java sources and main Maven build file are identical to the fork base `c7d150ab67`. Only the README and Java 8 publishing plugin version differ. The study switch and timing harness are outside production code.

</details>

<details>
<summary>Reproduce the paired benchmark with PowerShell 7 and a JDK</summary>

From the PR checkout, run `./mvnw.cmd -Dtest=HybridSccReuseTest test` on Windows or `./mvnw -Dtest=HybridSccReuseTest test` on Unix. Set `JAVA_HOME` to the same JDK (17 or later). Run the following in PowerShell 7 from the repository root. It uses the test classpath, writes the study sources and raw CSV to a new temporary directory and leaves the checkout unchanged.

```powershell
$ErrorActionPreference = 'Stop'
$work = Join-Path ([IO.Path]::GetTempPath()) ("neqsim-scc-" + [guid]::NewGuid())
[IO.Directory]::CreateDirectory($work) | Out-Null
[xml]$report = Get-Content -LiteralPath 'target/surefire-reports/TEST-neqsim.process.processmodel.HybridSccReuseTest.xml' -Raw
$cp = ($report.testsuite.properties.property | Where-Object name -EQ 'java.class.path').value
if (!$cp) { throw 'Run HybridSccReuseTest first' }
$code = [IO.File]::ReadAllText((Join-Path $PWD 'src/main/java/neqsim/process/processmodel/ProcessSystem.java'))
$line = 'finished = stationaryRecycleUnits(plan.iterativeSection);'
if (!$code.Contains($line)) { throw 'Check out the PR branch first' }
# Only the copy in the temporary directory gets the test switch.
$code = $code.Replace($line, 'if (!Boolean.getBoolean("study.disableScc")) { ' + $line + ' }')
[IO.File]::WriteAllText("$work/ProcessSystem.java", $code)
@'
import java.io.*;
import java.util.*;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.GasScrubber;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.graph.ProcessGraph;
import neqsim.process.processmodel.graph.ProcessNode;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Repeatable plant fixture, with no NeqSim timing or profiling changes in production. */
public final class SccStudy {
  final String mode;
  final boolean full;
  final ProcessSystem plant=new ProcessSystem("North field");
  final List<Recycle> loops=new ArrayList<>();
  final List<Compressor> compressors=new ArrayList<>();
  final List<Cooler> coolers=new ArrayList<>();
  final List<StreamInterface> liquids=new ArrayList<>();
  final List<StreamInterface> products=new ArrayList<>();
  final List<StreamInterface> branchGas=new ArrayList<>();
  final List<StreamInterface> inlets=new ArrayList<>();
  final List<Splitter> recSplit=new ArrayList<>();
  final List<Separator> vessels=new ArrayList<>();
  final Map<String,Double> expectedPressure=new LinkedHashMap<>();
  Stream feed,makeup;
  Splitter destinations;
  StreamInterface export,injection,oil;
  int commanded;
  double[] first;
  static double rate(StreamInterface s){return s.getFlowRate("kg/hr");}
  static double h(StreamInterface s){return s.getFluid().getEnthalpy();}
  static double component(StreamInterface s,int j){
    SystemInterface f=s.getFluid();
    return f.getTotalNumberOfMoles()*f.getPhase(0).getComponent(j).getz();
  }
  <T extends ProcessEquipmentInterface> T add(T unit){plant.add(unit);return unit;}
  SystemInterface fluid(double pressure,boolean wet) {
    SystemInterface f=new SystemSrkEos(303.15,pressure);
    String[] names={"methane","ethane","propane","n-butane","n-heptane","nC10"};
    double[] z=wet?new double[]{.67,.09,.07,.05,.07,.05}:new double[]{.94,.04,.02,0,0,0};
    for(int j=0;j<(full?6:3);j++)f.addComponent(names[j],z[j]);
    f.setMixingRule("classic"); return f;
  }
  Stream stream(String name,double pressure,double flow,boolean wet){
    Stream s=new Stream(name,fluid(pressure,wet));s.setFlowRate(flow,"kg/hr");return add(s);
  }
  StreamInterface mix(String name,StreamInterface...inputs){
    Mixer m=new Mixer(name);
    for(StreamInterface s:inputs)m.addStream(s);
    add(m);return m.getOutletStream();
  }
  Splitter split(String name,StreamInterface s,double...fractions){
    Splitter sp=new Splitter(name,s,fractions.length);sp.setSplitFactors(fractions);return add(sp);
  }
  StreamInterface valve(String name,StreamInterface s,double bar){
    ThrottlingValve v=new ThrottlingValve(name,s);v.setOutletPressure(bar,"bara");add(v);return v.getOutletStream();
  }
  Separator vessel(String name,StreamInterface s,boolean scrub){
    Separator v=scrub?new GasScrubber(name,s):new Separator(name,s);
    add(v);vessels.add(v);return v;
  }
  StreamInterface compress(String name,StreamInterface s,double bar,double kelvin){
    Compressor c=new Compressor(name+" compressor",s);
    c.setOutletPressure(bar,"bara");c.setUsePolytropicCalc(false);c.setIsentropicEfficiency(.77);
    compressors.add(add(c));expectedPressure.put(c.getName(),bar);
    Cooler cool=new Cooler(name+" aftercooler",c.getOutletStream());
    cool.setOutletTemperature(kelvin,"K");coolers.add(add(cool));
    Separator scrub=vessel(name+" scrubber",cool.getOutletStream(),true);
    liquids.add(scrub.getLiquidOutStream());
    return scrub.getGasOutStream();
  }
  StreamInterface train(String name,StreamInterface s,double suction,double...targets) {
    Stream back=stream(name+" return",suction,0,false);
    StreamInterface gas=mix(name+" suction",s,back);
    if(full){
      Separator scrub=vessel(name+" suction scrubber",gas,true);
      liquids.add(scrub.getLiquidOutStream());gas=scrub.getGasOutStream();
    }
    for(int j=0;j<targets.length;j++)gas=compress(name+" "+(j+1),gas,targets[j],308.15);
    Splitter sp=split(name+" takeoff",gas,.88,.12); recSplit.add(sp);
    StreamInterface returned=sp.getSplitStream(1);
    if(full)returned=valve(name+" recycle valve",returned,suction);
    Recycle r=new Recycle(name+" recycle");r.addStream(returned);r.setOutletStream(back);
    r.setFlowTolerance(1.e-7);r.setCompositionTolerance(1.e-8);r.setTemperatureTolerance(1.e-6);
    loops.add(add(r));return sp.getSplitStream(0);
  }
  SccStudy(String mode,boolean profile) {
    this.mode=mode;full=mode.startsWith("plant");plant.setProfilingEnabled(profile);
    feed=stream("shared production",full?42:22,60000,full);
    Splitter source=split("inlet manifold",feed,.35,.34,.31);
    makeup=stream("local makeup",full?30:22,3000,false);
    if(!full){
      for(int j=0;j<3;j++){
        StreamInterface s=source.getSplitStream(j);
        if(j==0)s=mix("local connection",s,makeup);
        branchGas.add(train("train"+(j+1),s,22));
      }
      export=mix("common export mixer",branchGas.toArray(new StreamInterface[0]));
    }else{
      List<StreamInterface> low=new ArrayList<>();
      double[] suction={30,26,22};
      for(int j=0;j<3;j++){
        String label="inlet"+(j+1);
        StreamInterface s=valve(label+" choke",source.getSplitStream(j),suction[j]);
        if(j==0)s=mix("local connection",s,makeup);
        Separator sep=vessel(label+" separator",s,false);
        inlets.add(sep.getGasOutStream());
        low.add(valve(label+" liquids letdown",sep.getLiquidOutStream(),9));
      }
      Separator second=vessel("second stage separator",mix("second stage feed",low.toArray(new StreamInterface[0])),false);
      Separator third=vessel("third stage separator",valve("third stage letdown",second.getLiquidOutStream(),3),false);
      oil=third.getLiquidOutStream(); liquids.add(oil);
      StreamInterface lp=compress("LP recovery",third.getGasOutStream(),9,308.15);
      StreamInterface mp=compress("MP recovery",mix("recovery suction",lp,second.getGasOutStream()),48,308.15);
      for(int j=0;j<3;j++)branchGas.add(train("train"+(j+1),inlets.get(j),suction[j],48));
      StreamInterface header=mix("common export mixer",branchGas.get(0),branchGas.get(1),branchGas.get(2),mp);
      destinations=split("gas allocation",header,.40,.60);
      injection=train("injection",destinations.getSplitStream(0),48,92,175);
      export=train("export",destinations.getSplitStream(1),48,68,95);
      products.add(injection);
    }
    products.add(export);products.addAll(liquids);
  }
  void change(int k){
    commanded=(k&1)==0?1:0;
    if(mode.endsWith("local"))makeup.setFlowRate(3000+300*commanded,"kg/hr");
    else if(mode.endsWith("shared"))feed.setFlowRate(60000+1200*commanded,"kg/hr");
    else if(mode.endsWith("injection"))recSplit.get(3).setSplitFactors(commanded==1?new double[]{.85,.15}:new double[]{.88,.12});
    else if(mode.endsWith("allocation"))destinations.setSplitFactors(commanded==1?new double[]{.43,.57}:new double[]{.40,.60});
  }
  void describe(){
    ProcessGraph g=plant.buildGraph();
    System.out.println(mode+" units="+g.getNodes().size()+" compressors="+compressors.size()+" vessels="+vessels.size());
    for(List<ProcessNode> comp:g.findStronglyConnectedComponents().getRecycleLoops()){
      StringBuilder row=new StringBuilder("SCC");
      for(ProcessNode n:comp) row.append(" | ").append(n.getEquipment().getName());
      System.out.println(row);
    }
  }
  static void close(String field,double actual,double target,double tolerance){
    if(!(Math.abs(actual-target)<=tolerance))throw new AssertionError(field+": "+actual+" wanted "+target+" +/- "+tolerance);
  }
  double[] check(UUID id,boolean verbose){
    if(!id.equals(plant.getCalculationIdentifier())||!plant.solved()||!plant.getRunStatus().isSuccess()
       ||!plant.getRunStatus().isConverged())throw new AssertionError(plant.getRunStatusJson());
    double input=60000+(mode.endsWith("shared")?1200*commanded:0);
    double local=3000+(mode.endsWith("local")?300*commanded:0);
    close("raw", rate(feed),input,1e-6);close("makeup",rate(makeup),local,1e-6);
    double out=0, hout=0, power=0, duty=0,maxSpecies=0;
    for(StreamInterface s:products){out+=rate(s);hout+=h(s);}
    for(Compressor c:compressors){
      if(!(c.isActive()&&c.getPower()>0))throw new AssertionError("inactive "+c.getName());
      close(c.getName(),c.getOutletStream().getPressure("bara"),expectedPressure.get(c.getName()),1e-6);
      power+=c.getPower();
    }
    for(Cooler c:coolers){duty+=c.getDuty();close(c.getName(),c.getOutletStream().getTemperature("K"),308.15,1e-5);}
    double massResidual=out-input-local;
    double energyResidual=hout-h(feed)-h(makeup)-power-duty;
    for(int j=0;j<(full?6:3);j++){
      double e=-component(feed,j)-component(makeup,j);
      for(StreamInterface s:products)e+=component(s,j);
      maxSpecies=Math.max(maxSpecies,Math.abs(e));
    }
    if(verbose)System.out.printf(Locale.ROOT,"massErr=%.9g kg/h maxMolErr=%.9g mol/s energyErr=%.9g W Q=%.9g W W=%.9g W export=%.8g injection=%.8g oil=%.8g%n",
       massResidual,maxSpecies,energyResidual,duty,power,rate(export),full?rate(injection):0,full?rate(oil):0);
    close("net mass",massResidual,0,0.1);
    close("max species residual",maxSpecies,0,0.002);
    close("energy W",energyResidual,0,Math.max(30,1.e-5*(Math.abs(power)+Math.abs(duty))));
    close("export pressure",export.getPressure("bara"),full?95:22,1e-6);
    if(full){
      if(!(rate(injection)>0&&rate(export)>0&&rate(oil)>0))throw new AssertionError("missing product");
      close("injection pressure",injection.getPressure("bara"),175,1e-6);
      close("oil pressure",oil.getPressure("bara"),3,1e-6);
      close("injection fraction",rate(destinations.getSplitStream(0))/(rate(destinations.getSplitStream(0))+rate(destinations.getSplitStream(1))),
        mode.endsWith("allocation")&&commanded==1?.43:.40,1e-7);
    }else{
      close("shared feed export",rate(export),input+local,.1);
      for(int j=0;j<3;j++)close("branch "+j,rate(branchGas.get(j)),input*(new double[]{.35,.34,.31})[j]+(j==0?local:0),.05);
    }
    ArrayList<Double> sig=new ArrayList<>();
    Collections.addAll(sig,rate(export),full?rate(injection):0.,full?rate(oil):0.,power,duty,out,hout);
    for(StreamInterface s:branchGas)sig.add(rate(s));
    for(int j=0;j<loops.size();j++){
      Recycle r=loops.get(j);
      if(!r.isActive()||!r.solved()||!id.equals(r.getCalculationIdentifier()))throw new AssertionError(r.getName());
      double frac=mode.endsWith("injection")&&j==3&&commanded==1?.15:.12;
      close("split",rate(r.getOutletStream()),rate(recSplit.get(j).getSplitStream(0))*frac/(1-frac),0.02);
      sig.add(rate(r.getOutletStream()));sig.add(r.getOutletStream().getTemperature("K"));
    }
    for(Compressor c:compressors)sig.add(c.getPower());
    for(StreamInterface s:products){
      sig.add(rate(s));sig.add(s.getTemperature("K"));sig.add(s.getPressure("bara"));
      for(int j=0;j<(full?6:3);j++)sig.add(component(s,j));
    }
    double[] x=new double[sig.size()];
    for(int j=0;j<x.length;j++){x[j]=sig.get(j);if(!Double.isFinite(x[j]))throw new AssertionError("nonfinite field "+j);}
    if(first!=null&&!mode.endsWith("shared")){
      for(int j=mode.endsWith("local")?8:7;j<10;j++)close("unchanged branch "+j,x[j],first[j],.02);
    }
    if(first==null)first=x;
    return x;
  }
  public static void main(String[] args)throws Exception{
    Locale.setDefault(Locale.ROOT);
    boolean trace=args[1].equals("trace");
    int warm=Integer.parseInt(args[2]), reps=Integer.parseInt(args[3]);
    try(PrintWriter w=new PrintWriter(args[0],"UTF-8")){
      for(String mode:args[4].split(",")){
        SccStudy p=new SccStudy(mode,trace);
        if(trace)p.describe();
        for(int k=-warm-1;k<reps;k++){
          if(k>=-warm)p.change(k);
          UUID id=new UUID(101,1+k+warm+1);
          long t=System.nanoTime();p.plant.run(id);long ns=System.nanoTime()-t;
          if(trace) {
            Map<String,double[]> stats=p.plant.getExecutionProfile();
            StringBuilder counts=new StringBuilder();
            for(Recycle r:p.loops)counts.append(" ").append(r.getName()).append("=").append((int)stats.get(r.getName())[1]);
            System.out.println(mode+" k="+k+" ms="+ns/1e6+counts);
            for(Map.Entry<String,double[]> x:stats.entrySet())w.printf("unit,%s,%d,%s,%.0f,%.9g%n",mode,k,x.getKey(),x.getValue()[1],x.getValue()[0]);
          }
          double[] sig=p.check(id,trace);
          if(k>=0||k==-warm-1){
            w.printf("solve,%s,%d,%d",mode,k,ns);
            for(double v:sig)w.print(","+Double.toString(v));w.println();w.flush();
          }
        }
      }
      if(w.checkError())throw new IOException("cannot write results");
    }
  }
}
'@ | Set-Content -LiteralPath "$work/SccStudy.java" -Encoding utf8NoBOM
@'
import java.io.PrintWriter;
import java.util.Locale;
import java.util.UUID;

/** Hot-JVM sensitivity check. The switch exists only in a disposable study copy of ProcessSystem. */
public class PairedStudy {
  public static void main(String[] args)throws Exception{
    Locale.setDefault(Locale.ROOT);
    try(PrintWriter w=new PrintWriter(args[0],"UTF-8")){
      w.println("mode,step,off_ns,on_ns,fields,max_abs_diff");
      for(String mode:args[1].split(",")){
        SccStudy[] cases={new SccStudy(mode,false),new SccStudy(mode,false)};
        for(int k=-13;k<24;k++){
          long[] ns=new long[2]; double[][] results=new double[2][];
          for(int pass=0;pass<2;pass++){
            int j=((k&3)==1||(k&3)==2)?1-pass:pass;
            SccStudy s=cases[j];
            if(k!=-13)s.change(k);
            System.setProperty("study.disableScc",Boolean.toString(j==0));
            UUID id=new UUID(602,k+14);
            long start=System.nanoTime();s.plant.run(id);ns[j]=System.nanoTime()-start;
            results[j]=s.check(id,false);
          }
          double md=0;
          for(int t=0;t<results[0].length;t++){
            SccStudy.close(mode+" field "+t,results[1][t],results[0][t],Math.max(1.e-6,Math.abs(results[0][t])*1.e-8));
            md=Math.max(md,Math.abs(results[0][t]-results[1][t]));
          }
          w.printf("%s,%d,%d,%d,%d,%.9g%n",mode,k,ns[0],ns[1],results[0].length,md);w.flush();
        }
        System.out.println("Checked "+mode);
      }
      if(w.checkError())throw new java.io.IOException("paired output failed");
    }
  }
}
'@ | Set-Content -LiteralPath "$work/PairedStudy.java" -Encoding utf8NoBOM
& "$env:JAVA_HOME/bin/javac" -encoding UTF-8 --release 17 -proc:none -cp "$cp" -d $work "$work/ProcessSystem.java" "$work/SccStudy.java" "$work/PairedStudy.java"
if ($LASTEXITCODE) { throw 'Study compilation failed' }
$modes = 'plant-local,plant-allocation,plant-injection,plant-shared,plant-same,mini-local,mini-shared'
& "$env:JAVA_HOME/bin/java" -Xms192m -Xmx640m '-XX:ActiveProcessorCount=4' '-Djava.awt.headless=true' -cp "$work$([IO.Path]::PathSeparator)$cp" PairedStudy "$work/paired.csv" $modes
if ($LASTEXITCODE) { throw 'Study comparison failed' }
Write-Output "Results in $work/paired.csv"
Import-Csv -LiteralPath "$work/paired.csv" | Where-Object { [int]$_.step -ge 0 } | Group-Object mode | ForEach-Object {
  $before = @($_.Group | ForEach-Object { [long]$_.off_ns } | Sort-Object)
  $after = @($_.Group | ForEach-Object { [long]$_.on_ns } | Sort-Object)
  if ($before.Count -ne 24) { throw 'Incomplete run' }
  $a = ($before[11] + $before[12]) / 2e6
  $b = ($after[11] + $after[12]) / 2e6
  $wins = @($_.Group | Where-Object { [long]$_.on_ns -lt [long]$_.off_ns }).Count
  '{0}  {1:F2} to {2:F2} ms  {3:F1}% saved  {4}/24 faster' -f $_.Name,$a,$b,(100*(1-$b/$a)),$wins
}
```

</details>