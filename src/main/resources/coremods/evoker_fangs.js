function initializeCoreMod() {
    var O = Java.type('org.objectweb.asm.Opcodes');
    var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var source = 'Lnet/minecraft/world/damagesource/DamageSource;';

    return {
        evoker_fangs: {
            target: {type: 'CLASS', name: 'net.minecraft.world.entity.projectile.EvokerFangs'},
            transformer: function(node) {
                for (var i = 0; i < node.methods.size(); i++) {
                    var method = node.methods.get(i);
                    if (method.desc !== '(Lnet/minecraft/world/entity/LivingEntity;)V'
                            || (method.name !== 'dealDamageTo' && method.name !== 'm_36944_')) continue;
                    var instructions = method.instructions.toArray();
                    for (var j = 0; j < instructions.length; j++) {
                        var call = instructions[j];
                        if (call.getOpcode() !== O.INVOKEVIRTUAL
                                || call.owner !== 'net/minecraft/world/damagesource/DamageSources'
                                || (call.name !== 'magic' && call.name !== 'm_269425_')
                                || call.desc !== '()' + source) continue;
                        // Only the ownerless branch uses magic(); leave indirectMagic() and both hurt calls intact.
                        method.instructions.insert(call, new Call(O.INVOKESTATIC,
                                'ru/pasha/adaptationwheel/server/DamageCategories',
                                'markOwnerlessFang', '(' + source + ')' + source, false));
                        return node;
                    }
                }
                return node;
            }
        }
    };
}
