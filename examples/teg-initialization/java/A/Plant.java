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
 static final String[] names={"methane","ethane","propane","n-butane","n-heptane","n-decane","nitrogen","CO2","benzene","toluene","water","TEG"};
 static final double[] dry={.8885,.05,.015,.005,.001,.0001,.02,.02,.0003,.0001,0,0};
 static final double[] base={50,30,160000,5000,55,110,202,102,40,4.8};
 static final double[] min={40,20,100000,3000,20,80,195,95,35,3};
 static final double[] max={70,40,220000,8000,100,150,204,110,50,7};
 static double[] glycol(double w) {double[] z=new double[12];z[10]=w;z[11]=1-w;return z;}
 static double[] vapour(){return new double[]{.69,.052,.009,.001,0,0,.005,.185,.002,.001,.055,0};}
 static Stream stream(String tag,double t,double p,double r,double[] z){
   SystemSrkCPAstatoil f=new SystemSrkCPAstatoil(t+273.15,p);
   for(int i=0;i<names.length;i++)f.addComponent(names[i],z[i]);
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
   gas=stream("Gas",x[1],x[0],x[2],dry);
   sat=new StreamSaturatorUtil("Saturator",gas);
   inlet=new ThreePhaseSeparator("Inlet separator",sat.getOutletStream());
   lean=stream("Lean",x[8],x[0],x[3],glycol(.03));
   vap=stream("Vapour",195,1.25,x[4]*1.06,vapour());
   hot=stream("Hot",196,1.25,x[3],glycol(.03));
   mid=stream("Intermediate",130,1.25,x[3],glycol(.03));
   tears=new Stream[]{lean,vap,hot,mid};
   abs=new Mixer("Absorber contact");abs.addStream(inlet.getGasOutStream());abs.addStream(lean);
   absorber=new Separator("Absorber",abs.getOutletStream());
   pre=new Heater("Preheat",absorber.getLiquidOutStream());
   flash=new ThrottlingValve("Flash valve",pre.getOutletStream());flash.setOutletPressure(x[9]);
   drum=new ThreePhaseSeparator("Flash drum",flash.getOutletStream());
   h1=new HeatExchanger("HEX1",drum.getWaterOutStream());h1.setFeedStream(1,mid);h1.setThermalEffectiveness(.40);h1.setGuessOutTemperature(365.15);
   h2=new HeatExchanger("HEX2",h1.getOutStream(0));h2.setFeedStream(1,hot);h2.setThermalEffectiveness(.58);h2.setGuessOutTemperature(413.15);
   lp=new ThrottlingValve("Regenerator valve",h2.getOutStream(0));lp.setOutletPressure(1.23);
   col=new DistillationColumn("Regenerator",1,true,true);
   col.addFeedStream(lp.getOutletStream(),1);col.addFeedStream(vap,0);
   col.getReboiler().setOutletTemperature(x[6]+273.15);col.getCondenser().setOutletTemperature(x[7]+273.15);
   col.setTopPressure(1.20);col.setBottomPressure(1.25);
   pre.setEnergyStream(col.getCondenser().getEnergyStream());
   after=new Heater("Recovery cooler",col.getGasOutStream());after.setOutletTemperature(308.15);
   knock=new ThreePhaseSeparator("Overhead separation",after.getOutletStream());
   split=new Splitter("Purge",knock.getGasOutStream(),2);split.setFlowRates(new double[]{x[4],-1},"kg/hr");
   blower=new Compressor("Blower",split.getSplitStream(0));blower.setOutletPressure(1.25);blower.setIsentropicEfficiency(.75);
   heat=new Heater("Gas heater",blower.getOutletStream());heat.setOutletTemperature(x[5]+273.15);
   contact=new Mixer("Stripper contact");contact.addStream(col.getLiquidOutStream());contact.addStream(heat.getOutletStream());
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
   for(ProcessEquipmentInterface e: List.<ProcessEquipmentInterface>of(gas,sat,inlet,lean,vap,hot,mid,abs,absorber,pre,flash,drum,h1,h2,lp,col,after,knock,split,blower,heat,contact,strip,cool,losses,mix,pump))add(e);
   for(Recycle r:loops)add(r);
   setPropertyInitLevel(Stream.PropertyInitLevel.DENSITY_ONLY);
 }
 List<StreamInterface> outputs(){return List.of(inlet.getOilOutStream(),inlet.getWaterOutStream(),absorber.getGasOutStream(),drum.getGasOutStream(),drum.getOilOutStream(),knock.getWaterOutStream(),knock.getOilOutStream(),split.getSplitStream(1));}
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
