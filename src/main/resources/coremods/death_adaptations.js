// Preserve Forge's cancellation check and retain items before vanilla destroys curses or drops inventory.
function initializeCoreMod() {
    var ASMAPI = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var Opcodes = Java.type('org.objectweb.asm.Opcodes');
    var MethodInsn = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var VarInsn = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Insn = Java.type('org.objectweb.asm.tree.InsnNode');
    var InsnList = Java.type('org.objectweb.asm.tree.InsnList');
    var serverPlayer = 'Lnet/minecraft/server/level/ServerPlayer;';
    var findSpawn = '(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;FZZ)';
    var respawnEvent = '(Lnet/minecraft/world/entity/player/Player;Z)';
    var rest = 'ru/pasha/adaptationwheel/server/RestAdaptations';
    var death = '(Lnet/minecraft/world/damagesource/DamageSource;)V';
    var hook = '(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z';
    return {
        'adaptationwheel_respawn_anchor': {
            target: {type: 'CLASS', name: 'net.minecraft.server.players.PlayerList'},
            transformer: function(node) {
                for (var i = 0; i < node.methods.size(); i++) {
                    var m = node.methods.get(i);
                    if (m.desc !== '(' + serverPlayer + 'Z)' + serverPlayer ||
                            (m.name !== 'respawn' && m.name !== 'm_11236_' && m.name !== ASMAPI.mapMethod('m_11236_'))) continue;
                    var calls = m.instructions.toArray(), find = null, event = null;
                    for (var j = 0; j < calls.length; j++) {
                        var call = calls[j];
                        if (call.getOpcode() !== Opcodes.INVOKESTATIC) continue;
                        if (call.owner === 'net/minecraft/world/entity/player/Player' && call.desc === findSpawn + 'Ljava/util/Optional;'
                                && (call.name === 'findRespawnPositionAndUseSpawnBlock' || call.name === 'm_36130_'
                                || call.name === ASMAPI.mapMethod('m_36130_'))) find = call;
                        if (call.owner === 'net/minecraftforge/event/ForgeEventFactory' && call.name === 'firePlayerRespawnEvent'
                                && call.desc === respawnEvent + 'V') event = call;
                    }
                    // Forge 47.4: firePlayerRespawnEvent is followed by ILOAD playAnchorSound, IFEQ.
                    if (find === null || event === null) continue;
                    var sound = event.getNext();
                    while (sound !== null && sound.getOpcode() < 0) sound = sound.getNext();
                    if (sound === null || sound.getOpcode() !== Opcodes.ILOAD) continue;
                    var branch = sound.getNext();
                    while (branch !== null && branch.getOpcode() < 0) branch = branch.getNext();
                    if (branch === null || branch.getOpcode() !== Opcodes.IFEQ) continue;
                    m.instructions.insertBefore(find, new VarInsn(Opcodes.ALOAD, 1));
                    m.instructions.set(find, new MethodInsn(Opcodes.INVOKESTATIC, rest, 'findRespawnPosition',
                            findSpawn.slice(0, -1) + serverPlayer + ')Ljava/util/Optional;', false));
                    var finish = new InsnList();
                    finish.add(new MethodInsn(Opcodes.INVOKESTATIC, rest, 'fireRespawnEvent', respawnEvent + 'Z', false));
                    finish.add(new VarInsn(Opcodes.ILOAD, sound.var));
                    finish.add(new Insn(Opcodes.IAND));
                    finish.add(new VarInsn(Opcodes.ISTORE, sound.var));
                    m.instructions.insertBefore(event, finish);
                    m.instructions.remove(event);
                    m.maxStack += 1;
                    return node;
                }
                return node;
            }
        },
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
