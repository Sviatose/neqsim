package neqsim.process.ml.initialization;

import java.util.*;
import java.nio.file.*;
import java.io.*;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.*;
import neqsim.process.equipment.separator.*;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.equipment.heatexchanger.*;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.util.*;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.processmodel.*;
import neqsim.thermo.system.*;
import com.google.gson.Gson;

/** Pilot, all quantities in bara, C and kg/h unless specified. */
public class Plant extends ProcessSystem {
 static final String layout=System.getProperty("layout","D");
 static final boolean twin=layout.equals("B"), parallel=layout.equals("C"), series=layout.equals("D");
 static final String[] names={"methane","ethane","propane","n-butane",parallel?"C7-C9_PC":"n-heptane",parallel?"C10-C12_PC":"n-decane","nitrogen","CO2","benzene","toluene","water","TEG"};
 static final double[] dry={.8885,.05,.015,.005,.001,.0001,.02,.02,.0003,.0001,0,0};
 static final double[] base={50,30,160000,5000,55,110,202,102,40,4.8};
 static final double[] min={40,20,100000,3000,20,80,195,95,35,3};
 static final double[] max={70,40,220000,8000,100,150,204,110,50,7};
 static final double[] dryB={.85218,.071,.022,.007,.0015,.0002,.018,.0275,.00045,.00017,0,0};
 static double[] glycol(double w) {double[] z=new double[12];z[10]=w;z[11]=1-w;return z;}
 static double[] vapour(){return new double[]{.69,.052,.009,.001,0,0,.005,.185,.002,.001,.055,0};}
 static Stream stream(String tag,double t,double p,double r,double[] z){
   SystemSrkCPAstatoil f=new SystemSrkCPAstatoil(t+273.15,p);
   for(int i=0;i<names.length;i++)if(!parallel||i!=4&&i!=5)f.addComponent(names[i],z[i]);
   if(parallel){
     // Add the stated cuts exactly once. An early bulk composition reset initializes CPA before rule 10.
     f.addTBPfraction("C7-C9",z[4],.107,.734);
     f.addTBPfraction("C10-C12",z[5],.151,.770);
   }
   f.setMixingRule(10);f.setMultiPhaseCheck(true);
   Stream s=new Stream(tag,f);s.setFlowRate(r,"kg/hr");return s;
 }
 Stream gas,lean,vap,hot,mid,makeup;
 StreamSaturatorUtil sat;
 ThreePhaseSeparator inlet,drum,knock;
 Mixer contact,abs,mix;
 Separator absorber,strip;
 ThrottlingValve flash,lp;
 HeatExchanger h1,h2;
 DistillationColumn col;
 Heater pre,cool,after,heat;
 Splitter split;
 Compressor blower;
 Pump pump;
 Calculator losses;
 Recycle[] loops;
 Stream[] tears;
 double[] point;
 Stream gasB;
 StreamSaturatorUtil satB;
 ThreePhaseSeparator inletB;
 Splitter leanSplit,richSplit,vapSplit;
 Separator absorberB;
 Mixer absB,combinedDry,combinedRich,combinedOverhead,combinedBottoms;
 Heater preB;
 DistillationColumn colB;
 StreamInterface product(){return parallel?combinedDry.getOutletStream():series?absorberB.getGasOutStream():absorber.getGasOutStream();}
 StreamInterface rich(){return twin?absorber.getLiquidOutStream():combinedRich.getOutletStream();}
 StreamInterface overhead(){return twin?combinedOverhead.getOutletStream():col.getGasOutStream();}
 StreamInterface bottoms(){return twin?combinedBottoms.getOutletStream():col.getLiquidOutStream();}
 double gasFlow(){return rate(gas)+(parallel?rate(gasB):0);}
 double rebDuty(){return col.getReboiler().getDuty()+(twin?colB.getReboiler().getDuty():0);}
 double condDuty(){return col.getCondenser().getDuty()+(twin?colB.getCondenser().getDuty():0);}
 double preDuty(){return pre.getDuty()+(twin?preB.getDuty():0);}
 double feedback(){return col.getCondenser().getEnergyStream().getDuty()+(twin?colB.getCondenser().getEnergyStream().getDuty():0);}
 void guessFeedback(double y){
   col.getCondenser().getEnergyStream().setDuty(twin?.6*y:y);
   if(twin)colB.getCondenser().getEnergyStream().setDuty(.4*y);
 }
 void secondColumnSpecs(double[] x){
    colB.getReboiler().setOutletTemperature(x[6]+273.15);colB.getCondenser().setOutletTemperature(x[7]+273.15);
    colB.setTopPressure(1.20);colB.setBottomPressure(1.25);
 }
 void setFeedRate(double[] x){
    gas.setFlowRate(x[2]*(parallel?.55:1),"kg/hr");
    if(parallel){gasB.setPressure(x[0],"bara");gasB.setTemperature(x[1]+3,"C");gasB.setFlowRate(x[2]*.45,"kg/hr");}
 }
 void bindExtra(ProcessSystem p){
   if(parallel){
     gasB=(Stream)p.getUnit("Gas B");satB=(StreamSaturatorUtil)p.getUnit("Saturator B");
     inletB=(ThreePhaseSeparator)p.getUnit("Inlet separator B");combinedDry=(Mixer)p.getUnit("Combined dry gas");
   }
   if(!twin){
      leanSplit=(Splitter)p.getUnit("Lean distributor");absB=(Mixer)p.getUnit("Absorber B contact");absorberB=(Separator)p.getUnit("Absorber B");
      combinedRich=(Mixer)p.getUnit("Combined rich TEG");
   }else{
      preB=(Heater)p.getUnit("Preheat B");colB=(DistillationColumn)p.getUnit("Regenerator B");
      richSplit=(Splitter)p.getUnit("Rich distributor");vapSplit=(Splitter)p.getUnit("Vapour distributor");
      combinedOverhead=(Mixer)p.getUnit("Combined overhead");combinedBottoms=(Mixer)p.getUnit("Combined bottoms");
      if(preB.getEnergyStream()!=colB.getCondenser().getEnergyStream()||colB.getFeedTrayNumber(vapSplit.getSplitStream(1))!=0||colB.getFeedTrayNumber(richSplit.getSplitStream(1))!=1)throw new IllegalArgumentException("second column not connected");
   }
 }
 List<StreamInterface> extras(){
   List<StreamInterface> s=new ArrayList<>();
   if(twin)Collections.addAll(s,preB.getOutletStream(),richSplit.getSplitStream(0),richSplit.getSplitStream(1),vapSplit.getSplitStream(0),vapSplit.getSplitStream(1),col.getGasOutStream(),col.getLiquidOutStream(),colB.getGasOutStream(),colB.getLiquidOutStream());
   else Collections.addAll(s,leanSplit.getSplitStream(0),leanSplit.getSplitStream(1),absorber.getGasOutStream(),absorber.getLiquidOutStream(),absorberB.getGasOutStream(),absorberB.getLiquidOutStream());
   if(parallel)Collections.addAll(s,gasB,satB.getOutletStream(),inletB.getGasOutStream(),inletB.getOilOutStream(),inletB.getWaterOutStream());
   return s;
 }
 static final Gson G=new Gson();
 static double rate(StreamInterface s){return s.getFlowRate("kg/hr");}
 Recycle loop(StreamInterface in,Stream s){
    Recycle r=new Recycle(s.getName()+" recycle");r.addStream(in);r.setOutletStream(s);
    r.setTemperatureTolerance(2e-4);r.setFlowTolerance(2e-6);r.setCompositionTolerance(5e-7);r.setPressureTolerance(1e-5);
    return r;
 }
 Plant(double[] x){
   super("Twelve-component CPA dehydration");point=x.clone();
   if(Definition.text!=null){
     Definition.load(this,x);
     return;
   }
   gas=stream("Gas",x[1],x[0],x[2]*(parallel?.55:1),dry);
   sat=new StreamSaturatorUtil("Saturator",gas);
   inlet=new ThreePhaseSeparator("Inlet separator",sat.getOutletStream());
   lean=stream("Lean",x[8],x[0],x[3],glycol(.03));
   vap=stream("Vapour",195,1.25,x[4]*1.06,vapour());
   hot=stream("Hot",196,1.25,x[3],glycol(.03));
   mid=stream("Intermediate",130,1.25,x[3],glycol(.03));
   tears=new Stream[]{lean,vap,hot,mid};
   if(parallel){
     gasB=stream("Gas B",x[1]+3,x[0],x[2]*.45,dryB);
     satB=new StreamSaturatorUtil("Saturator B",gasB);
     inletB=new ThreePhaseSeparator("Inlet separator B",satB.getOutletStream());
   }
   if(!twin){
     leanSplit=new Splitter("Lean distributor",lean,2);
     leanSplit.setSplitFactors(parallel?new double[]{.55,.45}:new double[]{.4,.6});
   }
   abs=new Mixer("Absorber contact");abs.addStream(inlet.getGasOutStream());abs.addStream(twin?lean:leanSplit.getSplitStream(0));
   absorber=new Separator("Absorber",abs.getOutletStream());
   if(!twin){
     absB=new Mixer("Absorber B contact");absB.addStream(parallel?inletB.getGasOutStream():absorber.getGasOutStream());absB.addStream(leanSplit.getSplitStream(1));
     absorberB=new Separator("Absorber B",absB.getOutletStream());
     combinedRich=new Mixer("Combined rich TEG");combinedRich.addStream(absorber.getLiquidOutStream());combinedRich.addStream(absorberB.getLiquidOutStream());
     if(parallel){
       combinedDry=new Mixer("Combined dry gas");combinedDry.addStream(absorber.getGasOutStream());combinedDry.addStream(absorberB.getGasOutStream());
     }
   }
   pre=new Heater("Preheat",rich());
   if(twin)preB=new Heater("Preheat B",pre.getOutletStream());
   flash=new ThrottlingValve("Flash valve",twin?preB.getOutletStream():pre.getOutletStream());flash.setOutletPressure(x[9]);
   drum=new ThreePhaseSeparator("Flash drum",flash.getOutletStream());
   h1=new HeatExchanger("HEX1",drum.getWaterOutStream());h1.setFeedStream(1,mid);h1.setThermalEffectiveness(.40);h1.setGuessOutTemperature(365.15);
   h2=new HeatExchanger("HEX2",h1.getOutStream(0));h2.setFeedStream(1,hot);h2.setThermalEffectiveness(.58);h2.setGuessOutTemperature(413.15);
   lp=new ThrottlingValve("Regenerator valve",h2.getOutStream(0));lp.setOutletPressure(1.23);
   col=new DistillationColumn("Regenerator",1,true,true);
   if(twin){
     richSplit=new Splitter("Rich distributor",lp.getOutletStream(),2);richSplit.setSplitFactors(new double[]{.60,.40});
     vapSplit=new Splitter("Vapour distributor",vap,2);vapSplit.setSplitFactors(new double[]{.60,.40});
     col.addFeedStream(richSplit.getSplitStream(0),1);col.addFeedStream(vapSplit.getSplitStream(0),0);
     colB=new DistillationColumn("Regenerator B",2,true,true);
     colB.addFeedStream(richSplit.getSplitStream(1),1);colB.addFeedStream(vapSplit.getSplitStream(1),0);secondColumnSpecs(x);
     preB.setEnergyStream(colB.getCondenser().getEnergyStream());
     combinedOverhead=new Mixer("Combined overhead");combinedOverhead.addStream(col.getGasOutStream());combinedOverhead.addStream(colB.getGasOutStream());
     combinedBottoms=new Mixer("Combined bottoms");combinedBottoms.addStream(col.getLiquidOutStream());combinedBottoms.addStream(colB.getLiquidOutStream());
   } else { col.addFeedStream(lp.getOutletStream(),1);col.addFeedStream(vap,0); }
   col.getReboiler().setOutletTemperature(x[6]+273.15);col.getCondenser().setOutletTemperature(x[7]+273.15);
   col.setTopPressure(1.20);col.setBottomPressure(1.25);
   pre.setEnergyStream(col.getCondenser().getEnergyStream());
   after=new Heater("Recovery cooler",overhead());after.setOutletTemperature(308.15);
   knock=new ThreePhaseSeparator("Overhead separation",after.getOutletStream());
   split=new Splitter("Purge",knock.getGasOutStream(),2);split.setFlowRates(new double[]{x[4],-1},"kg/hr");
   blower=new Compressor("Blower",split.getSplitStream(0));blower.setOutletPressure(1.25);blower.setIsentropicEfficiency(.75);
   heat=new Heater("Gas heater",blower.getOutletStream());heat.setOutletTemperature(x[5]+273.15);
   contact=new Mixer("Stripper contact");contact.addStream(bottoms());contact.addStream(heat.getOutletStream());
   strip=new Separator("Stripper",contact.getOutletStream());
   cool=new Heater("Lean cooler",h1.getOutStream(1));cool.setOutletTemperature(x[8]+273.15);
   makeup=stream("TEG makeup",40,1.25,.001,glycol(0));
   losses=new Calculator("TEG makeup calculator");
   for(StreamInterface s:outputs())losses.addInputVariable(s);
   losses.setOutputVariable(makeup);
   mix=new Mixer("Makeup mixer");mix.addStream(cool.getOutletStream());mix.addStream(makeup);
   pump=new Pump("Lean pump",mix.getOutletStream());pump.setOutletPressure(x[0]);pump.setIsentropicEfficiency(.75);
   loops=new Recycle[]{loop(pump.getOutletStream(),lean),loop(strip.getGasOutStream(),vap),loop(strip.getLiquidOutStream(),hot),loop(h2.getOutStream(1),mid)};
   loops[0].setDownstreamProperty("flow rate");
   for(ProcessEquipmentInterface e: new ProcessEquipmentInterface[]{gas,sat,inlet,gasB,satB,inletB,lean,vap,hot,mid,leanSplit,abs,absorber,absB,absorberB,combinedDry,combinedRich,pre,preB,flash,drum,h1,h2,lp,richSplit,vapSplit,col,colB,combinedOverhead,combinedBottoms,after,knock,split,blower,heat,contact,strip,cool,losses,mix,pump})if(e!=null)add(e);
   for(Recycle r:loops)add(r);
   setPropertyInitLevel(Stream.PropertyInitLevel.DENSITY_ONLY);
 }
 List<StreamInterface> outputs(){var out=new ArrayList<>(List.of(inlet.getOilOutStream(),inlet.getWaterOutStream(),product(),drum.getGasOutStream(),drum.getOilOutStream(),knock.getWaterOutStream(),knock.getOilOutStream(),split.getSplitStream(1)));
   if(parallel){out.add(inletB.getOilOutStream());out.add(inletB.getWaterOutStream());}
   return out;
 }
 static void log(String s){
   try {Files.writeString(Path.of(System.getProperty("progress","trace.txt")),java.time.LocalTime.now()+" "+s+"\n",StandardOpenOption.APPEND,StandardOpenOption.CREATE);}
   catch(IOException e){throw new UncheckedIOException(e);}
 }
 public static void main(String[] args)throws Exception {
   log("begin");Plant a=new Plant(base);
   Files.writeString(Path.of("TEG_process_raw.json"),a.toJson());log("built");
   if(args.length==0){a.run();log(a.getRunStatusJson());}
   else for(ProcessEquipmentInterface e:a.getUnitOperations()){
     e.run();StringBuilder line=new StringBuilder(e.getName());
     for(StreamInterface o:e.getOutletStreams())line.append(String.format(Locale.ROOT," %.4f kg at %.2f C",rate(o),o.getTemperature("C")));
     log(line.toString());
   }
   log(a.col.getLastSolveStatusReason()+" vent "+rate(a.split.getSplitStream(1)));
 }
}
