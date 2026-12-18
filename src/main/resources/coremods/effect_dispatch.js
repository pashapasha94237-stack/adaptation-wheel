// Guard the periodic entry; keep original invocations for required mixins.
function initializeCoreMod(){
 var A=Java.type('net.minecraftforge.coremod.api.ASMAPI'),O=Java.type('org.objectweb.asm.Opcodes');
 var List=Java.type('org.objectweb.asm.tree.InsnList'),Call=Java.type('org.objectweb.asm.tree.MethodInsnNode');
 var Var=Java.type('org.objectweb.asm.tree.VarInsnNode'),Insn=Java.type('org.objectweb.asm.tree.InsnNode');
 var Jump=Java.type('org.objectweb.asm.tree.JumpInsnNode'),Label=Java.type('org.objectweb.asm.tree.LabelNode'),Frame=Java.type('org.objectweb.asm.tree.FrameNode');
 var instance='Lnet/minecraft/world/effect/MobEffectInstance;',entity='Lnet/minecraft/world/entity/Entity;';
 var living='Lnet/minecraft/world/entity/LivingEntity;',effect='Lnet/minecraft/world/effect/MobEffect;';
 var projectile='Lnet/minecraft/world/entity/projectile/Projectile;';
 var negative='ru/pasha/adaptationwheel/server/NegativeEffects',kind='L'+negative+'$Application;';
 var source='Lnet/minecraft/world/damagesource/DamageSource;';
 function named(method,dev,srg){return method.name===dev || method.name===srg || method.name===A.mapMethod(srg);}
 function projectilePayload(className, dev, srg, descriptor) {
  return {target:{type:'CLASS',name:'net.minecraft.world.entity.projectile.'+className},transformer:function(node){
   for(var i=0;i<node.methods.size();i++){
    var method=node.methods.get(i);
    if(!named(method,dev,srg) || method.desc!==descriptor)continue;
    for(var n=method.instructions.getFirst();n!==null;){
     var next=n.getNext();
     if(n.getOpcode()===O.INVOKEVIRTUAL && n.owner==='net/minecraft/world/entity/LivingEntity'
         && named(n,'addEffect','m_147207_') && n.desc==='('+instance+entity+')Z'){
      // Vanilla passes the shooter. The adapter forwards that argument and scopes the carrier separately.
      method.instructions.insertBefore(n,new Var(O.ALOAD,0));
      method.instructions.set(n,new Call(O.INVOKESTATIC,negative,'addProjectileEffect',
          '('+living+instance+entity+projectile+')Z',false));
      method.maxStack=Math.max(method.maxStack,4);
     }
     n=next;
    }
   }
   return node;
  }};
 }
 return {
  tipped_arrow_payload:projectilePayload('Arrow','doPostHurtEffects','m_7761_','('+living+')V'),
  spectral_arrow_payload:projectilePayload('SpectralArrow','doPostHurtEffects','m_7761_','('+living+')V'),
  splash_potion_payload:projectilePayload('ThrownPotion','applySplash','m_37547_','(Ljava/util/List;'+entity+')V'),
  accepted_effect_refresh:{target:{type:'CLASS',name:'net.minecraft.world.entity.LivingEntity'},transformer:function(node){
   for(var i=0;i<node.methods.size();i++){
    var method=node.methods.get(i);
    if(!named(method,'addEffect','m_147207_') || method.desc!=='('+instance+entity+')Z')continue;
    for(var n=method.instructions.getFirst();n!==null;n=n.getNext()){
     if(n.getOpcode()===O.INVOKEVIRTUAL && n.owner==='net/minecraft/world/entity/LivingEntity'
         && named(n,'onEffectAdded','m_142540_') && n.desc==='('+instance+entity+')V'){
      var initial=new List();
      initial.add(new Var(O.ALOAD,0));
      initial.add(new Var(O.ALOAD,1));
      initial.add(new Var(O.ALOAD,2));
      initial.add(new Call(O.INVOKESTATIC,negative,'afterInitial','('+living+instance+entity+')V',false));
      method.instructions.insert(n,initial);
     }
     if(n.getOpcode()!==O.INVOKEVIRTUAL || n.owner!=='net/minecraft/world/effect/MobEffectInstance'
       || !named(n,'update','m_19558_') || n.desc!=='('+instance+')Z')continue;
     // Keep the original virtual update and its result. The temporary spans only this call.
     var slot=method.maxLocals++,before=new List(),after=new List();
     before.add(new Insn(O.DUP2));
     before.add(new Call(O.INVOKESTATIC,negative,'refreshKind','('+instance+instance+')'+kind,false));
     before.add(new Var(O.ASTORE,slot));
     method.instructions.insertBefore(n,before);
     after.add(new Insn(O.DUP));
     after.add(new Var(O.ALOAD,slot));
     after.add(new Var(O.ALOAD,0));
     after.add(new Var(O.ALOAD,1));
     after.add(new Var(O.ALOAD,2));
     after.add(new Call(O.INVOKESTATIC,negative,'afterRefresh','(Z'+kind+living+instance+entity+')V',false));
     method.instructions.insert(n,after);
     method.maxStack=Math.max(method.maxStack,6);
    }
   }
   return node;
  }},
  instant_effect_source:{target:{type:'CLASS',name:'net.minecraft.world.effect.MobEffect'},transformer:function(node){
   for(var i=0;i<node.methods.size();i++){
    var method=node.methods.get(i);
    if(!named(method,'applyInstantenousEffect','m_19461_') || method.desc!=='('+entity+entity+living+'ID)V')continue;
    for(var n=method.instructions.getFirst();n!==null;n=n.getNext()){
     if(n.getOpcode()!==O.INVOKEVIRTUAL || n.owner!=='net/minecraft/world/damagesource/DamageSources'
       || !named(n,'indirectMagic','m_269104_') || n.desc!=='('+entity+entity+')'+source)continue;
     var after=new List();
     after.add(new Insn(O.DUP));
     after.add(new Var(O.ALOAD,0));
     after.add(new Var(O.ALOAD,3));
     after.add(new Call(O.INVOKESTATIC,'ru/pasha/adaptationwheel/server/DamageCategories','markConsumedHarm',
         '('+source+effect+living+')V',false));
     method.instructions.insert(n,after);
     method.maxStack=Math.max(method.maxStack,5);
     break;
    }
   }
   return node;
  }},
  periodic_effect_entry:{target:{type:'CLASS',name:'net.minecraft.world.effect.MobEffectInstance'},transformer:function(node){
  for(var i=0;i<node.methods.size();i++){
   var m=node.methods.get(i);
   if(m.desc!=='(Lnet/minecraft/world/entity/LivingEntity;)V'||(m.access&(O.ACC_STATIC|O.ACC_ABSTRACT|O.ACC_NATIVE))!==0)continue;
   var periodic=false;
   for(var n=m.instructions.getFirst();n!==null;n=n.getNext())
    if(n.getOpcode()===O.INVOKEVIRTUAL&&n.owner==='net/minecraft/world/effect/MobEffect'&&n.desc==='(Lnet/minecraft/world/entity/LivingEntity;I)V')periodic=true;
   if(!periodic)continue;
   var start=new List(),next=new Label();start.add(new Var(O.ALOAD,0));
   start.add(new Var(O.ALOAD,1));
   start.add(new Call(O.INVOKESTATIC,'ru/pasha/adaptationwheel/server/NegativeEffects','skipNativeInstance','(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/LivingEntity;)Z',false));
   start.add(new Jump(O.IFEQ,next));start.add(new Insn(O.RETURN));start.add(next);start.add(new Frame(O.F_SAME,0,null,0,null));
   m.instructions.insert(start);m.maxStack=Math.max(m.maxStack,2);
  }return node;
 }}};
}
