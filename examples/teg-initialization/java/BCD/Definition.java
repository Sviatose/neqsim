package neqsim.process.ml.initialization;

import static neqsim.process.ml.initialization.Plant.*;
import java.util.*;
import java.nio.file.*;
import neqsim.process.processmodel.*;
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

/** Bind the live units that came from the normal JSON reader to the benchmark instruments. */
public class Definition {
 static String text;
 static void load(Plant a,double[] x){
   var r=ProcessSystem.fromJson(text);
   if(!r.isSuccess()||!r.getWarnings().isEmpty())throw new IllegalStateException(G.toJson(r.getWarnings())+G.toJson(r.getErrors()));
   var p=r.getProcessSystem();
   for(var u:p.getUnitOperations())a.add(u);
   a.gas=(Stream)p.getUnit("Gas");a.sat=(StreamSaturatorUtil)p.getUnit("Saturator");a.inlet=(ThreePhaseSeparator)p.getUnit("Inlet separator");
   a.lean=(Stream)p.getUnit("Lean");a.vap=(Stream)p.getUnit("Vapour");a.hot=(Stream)p.getUnit("Hot");a.mid=(Stream)p.getUnit("Intermediate");
   a.tears=new Stream[]{a.lean,a.vap,a.hot,a.mid};a.loops=new Recycle[4];
   a.abs=(Mixer)p.getUnit("Absorber contact");a.absorber=(Separator)p.getUnit("Absorber");
   a.pre=(Heater)p.getUnit("Preheat");a.flash=(ThrottlingValve)p.getUnit("Flash valve");a.drum=(ThreePhaseSeparator)p.getUnit("Flash drum");
   a.h1=(HeatExchanger)p.getUnit("HEX1");a.h2=(HeatExchanger)p.getUnit("HEX2");
   a.lp=(ThrottlingValve)p.getUnit("Regenerator valve");a.col=(DistillationColumn)p.getUnit("Regenerator");
   a.after=(Heater)p.getUnit("Recovery cooler");a.knock=(ThreePhaseSeparator)p.getUnit("Overhead separation");
   a.split=(Splitter)p.getUnit("Purge");a.blower=(Compressor)p.getUnit("Blower");a.heat=(Heater)p.getUnit("Gas heater");
   a.contact=(Mixer)p.getUnit("Stripper contact");a.strip=(Separator)p.getUnit("Stripper");a.cool=(Heater)p.getUnit("Lean cooler");
   a.makeup=(Stream)p.getUnit("boundary_TEG_makeup");a.losses=(Calculator)p.getUnit("TEG makeup calculator");
   a.mix=(Mixer)p.getUnit("Makeup mixer");a.pump=(Pump)p.getUnit("Lean pump");
   for(int i=0;i<4;i++){
     a.loops[i]=(Recycle)p.getUnit(a.tears[i].getName()+" recycle");
     if(a.loops[i].getOutletStream()!=a.tears[i])throw new IllegalStateException("recycle "+i);
   }
   a.bindExtra(p);
   if(a.losses.getOutputVariable()!=a.makeup||!a.losses.getInputVariable().equals(a.outputs())) throw new IllegalStateException("makeup ports");
   if(a.pre.getEnergyStream()!=a.col.getCondenser().getEnergyStream()||!a.pre.isSetEnergyStream())throw new IllegalStateException("energy link");
   if(a.col.getFeedTrayNumber(twin?a.vapSplit.getSplitStream(0):a.vap)!=0||a.col.getFeedTrayNumber(twin?a.richSplit.getSplitStream(0):a.lp.getOutletStream())!=1)throw new IllegalStateException("tray feeds");
   if(!Double.valueOf(.4).equals(a.h1.getSpecifiedEffectiveness()) || !Double.valueOf(.58).equals(a.h2.getSpecifiedEffectiveness()))throw new IllegalStateException("HX modes");
   if(Math.abs(a.pump.getPressureSetpointBara()-50)>1e-8)throw new IllegalStateException("pump spec");
   if(Math.abs(a.after.getSpecifiedOutletTemperature()-308.15)>1e-7||Math.abs(a.heat.getSpecifiedOutletTemperature()-383.15)>1e-7)throw new IllegalStateException("heater specs");
   a.setPropertyInitLevel(Stream.PropertyInitLevel.DENSITY_ONLY);
   if(!Arrays.equals(x,base))Seed.change(a,x);
 }
}
