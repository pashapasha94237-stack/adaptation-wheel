// Preserve Forge's cancellation check and retain items before vanilla destroys curses or drops inventory.
function initializeCoreMod() {
    var ASMAPI = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var Opcodes = Java.type('org.objectweb.asm.Opcodes');
    var MethodInsn = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var death = '(Lnet/minecraft/world/damagesource/DamageSource;)V';
    var hook = '(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z';
    return {
        'adaptationwheel_retain_items': {
            target: {type: 'CLASS', name: 'net.minecraft.server.level.ServerPlayer'},
            transformer: function(node) {
                for (var i = 0; i < node.methods.size(); i++) {
                    var m = node.methods.get(i);
                    if (m.desc !== death || (m.name !== 'die' && m.name !== 'm_6667_' && m.name !== ASMAPI.mapMethod('m_6667_'))) continue;
                    var instructions = m.instructions.toArray();
                    for (var j = 0; j < instructions.length; j++) {
                        var call = instructions[j];
                        if (call.getOpcode() !== Opcodes.INVOKESTATIC || call.owner !== 'net/minecraftforge/common/ForgeHooks'
                                || call.name !== 'onLivingDeath' || call.desc !== hook) continue;
                        m.instructions.set(call, new MethodInsn(Opcodes.INVOKESTATIC,
                            'ru/pasha/adaptationwheel/server/DeathAdaptations', 'onLivingDeath', hook, false));
                        return node;
                    }
                }
                return node;
            }
        }
    };
}
