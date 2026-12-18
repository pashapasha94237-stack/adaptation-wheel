function initializeCoreMod() {
    var O = Java.type('org.objectweb.asm.Opcodes');
    var InsnList = Java.type('org.objectweb.asm.tree.InsnList');
    var InsnNode = Java.type('org.objectweb.asm.tree.InsnNode');
    var MethodInsnNode = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var ASMAPI = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var entity = 'net/minecraft/world/entity/Entity';
    var compoundTag = 'Lnet/minecraft/nbt/CompoundTag;';

    return {
        player_persistence: {
            target: {type: 'CLASS', name: 'net.minecraft.world.entity.Entity'},
            transformer: function(node) {
                for (var i = 0; i < node.methods.size(); i++) {
                    var method = node.methods.get(i);
                    if (method.desc !== '(' + compoundTag + ')' + compoundTag
                            || (method.name !== 'saveWithoutId' && method.name !== 'm_20240_')) continue;
                    var instructions = method.instructions.toArray();
                    for (var j = 0; j < instructions.length; j++) {
                        var read = instructions[j];
                        if (read.getOpcode() !== O.GETFIELD || read.owner !== entity
                                || read.name !== 'persistentData' || read.desc !== compoundTag) continue;
                        var next = read.getNext();
                        while (next !== null && next.getOpcode() < 0) next = next.getNext();
                        if (next === null || next.getOpcode() !== O.IFNULL) continue;

                        // Run before the null check so Forge can also copy a newly created tag.
                        // The entity reference is already on the stack for GETFIELD.
                        var hook = new InsnList();
                        hook.add(new InsnNode(O.DUP));
                        hook.add(new MethodInsnNode(O.INVOKESTATIC, 'ru/pasha/adaptationwheel/server/AdaptationEvents',
                                'beforeEntitySave', '(L' + entity + ';)V', false));
                        method.instructions.insertBefore(read, hook);
                        return node;
                    }
                }
                ASMAPI.log('ERROR', 'Adaptation Wheel could not attach its player save hook before ForgeData.');
                return node;
            }
        }
    };
}
