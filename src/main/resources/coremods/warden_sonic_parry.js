function initializeCoreMod() {
    var O = Java.type('org.objectweb.asm.Opcodes');
    var InsnList = Java.type('org.objectweb.asm.tree.InsnList');
    var VarInsn = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var Jump = Java.type('org.objectweb.asm.tree.JumpInsnNode');
    var Label = Java.type('org.objectweb.asm.tree.LabelNode');
    var Insn = Java.type('org.objectweb.asm.tree.InsnNode');
    var Frame = Java.type('org.objectweb.asm.tree.FrameNode');
    var warden = 'net/minecraft/world/entity/monster/warden/Warden';
    var target = 'Lnet/minecraft/world/entity/LivingEntity;';
    var impact = '(L' + warden + ';Lnet/minecraft/server/level/ServerLevel;' + target + ')V';

    return {
        warden_sonic_parry: {
            target: {type: 'CLASS', name: 'net.minecraft.world.entity.ai.behavior.warden.SonicBoom'},
            transformer: function(node) {
                for (var i = 0; i < node.methods.size(); i++) {
                    var method = node.methods.get(i);
                    if (method.desc !== impact || (method.name !== 'lambda$tick$2' && method.name !== 'm_217701_')) continue;
                    var calls = method.instructions.toArray();
                    for (var j = 0; j < calls.length; j++) {
                        var sound = calls[j];
                        if (sound.getOpcode() !== O.INVOKEVIRTUAL || sound.owner !== warden
                                || sound.desc !== '(Lnet/minecraft/sounds/SoundEvent;FF)V'
                                || (sound.name !== 'playSound' && sound.name !== 'm_5496_')) continue;
                        // The particles and boom have played. The remaining impact is hurt, then an unconditional push.
                        var guard = new InsnList();
                        var vanilla = new Label();
                        guard.add(new VarInsn(O.ALOAD, 0)); // Warden
                        guard.add(new VarInsn(O.ALOAD, 2)); // target
                        guard.add(new Call(O.INVOKESTATIC, 'ru/pasha/adaptationwheel/server/ExterminationSwordEvents',
                                'parryWardenWave', '(L' + warden + ';' + target + ')Z', false));
                        guard.add(new Jump(O.IFEQ, vanilla));
                        guard.add(new Insn(O.RETURN));
                        guard.add(vanilla);
                        // From the particle loop exit through playSound, the local types stay the same.
                        // Keep the frame format supplied by the class reader (expanded or compressed).
                        var frame = sound.getPrevious();
                        while (frame !== null && !(frame instanceof Frame)) frame = frame.getPrevious();
                        // A full frame contains at least the wave direction in slot 5.
                        // APPEND/CHOP carry at most three locals and cannot be repeated.
                        guard.add(frame !== null && frame.local !== null && frame.local.size() >= 6
                                ? frame.clone(null) : new Frame(O.F_SAME, 0, null, 0, null));
                        method.instructions.insert(sound, guard);
                        return node;
                    }
                }
                return node;
            }
        }
    };
}
