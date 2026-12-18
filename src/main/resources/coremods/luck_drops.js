function initializeCoreMod() {
    var O = Java.type('org.objectweb.asm.Opcodes');
    var ASM = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var L = Java.type('org.objectweb.asm.tree.InsnList');
    var Var = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var Field = Java.type('org.objectweb.asm.tree.FieldInsnNode');
    var server = 'ru/pasha/adaptationwheel/server/LuckAdaptations';
    var level = 'Lnet/minecraft/world/level/Level;';
    var serverLevel = 'Lnet/minecraft/server/level/ServerLevel;';
    var block = 'net/minecraft/world/level/block/Block';
    var state = 'Lnet/minecraft/world/level/block/state/BlockState;';
    var pos = 'Lnet/minecraft/core/BlockPos;';
    var be = 'Lnet/minecraft/world/level/block/entity/BlockEntity;';
    var entity = 'Lnet/minecraft/world/entity/Entity;';
    var stack = 'Lnet/minecraft/world/item/ItemStack;';
    var hook = 'Lnet/minecraft/world/entity/projectile/FishingHook;';
    var loot = 'net/minecraft/world/level/storage/loot/';
    var list = 'Ljava/util/List;';
    var params = 'L' + loot + 'LootParams;';
    var context = 'L' + loot + 'LootContext;';
    var consumer = 'Ljava/util/function/Consumer;';
    var fastList = 'Lit/unimi/dsi/fastutil/objects/ObjectArrayList;';
    var loc = 'Lnet/minecraft/resources/ResourceLocation;';
    function named(actual, official, srg) {
        return actual === official || actual === srg || actual === ASM.mapMethod(srg);
    }

    return {
        fortune_drops: {target: {type: 'CLASS', name: block.replace(/\//g,'.')}, transformer: function(node) {
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (method.desc !== '(' + state + level + pos + be + entity + stack + 'Z)V') continue;
                var desc = '(' + state + serverLevel + pos + be + entity + stack + ')' + list;
                var code = method.instructions.toArray();
                for (var j = 0; j < code.length; j++) {
                    var call = code[j];
                    if (call.getOpcode() === O.INVOKESTATIC && call.owner === block && call.desc === desc
                            && named(call.name,'getDrops','m_49874_')) {
                        method.instructions.set(call,new Call(O.INVOKESTATIC,server,'rollMining',desc,false));
                        return node;
                    }
                }
            }
            return node;
        }},
        real_fishing: {target: {type: 'CLASS', name: 'net.minecraft.world.entity.projectile.FishingHook'}, transformer: function(node) {
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (method.desc !== '(' + stack + ')I' || !named(method.name,'retrieve','m_37156_')) continue;
                var roll = null, slot = -1, accepted = null;
                var code = method.instructions.toArray();
                for (var j = 0; j < code.length; j++) {
                    var call = code[j], next = call.getNext();
                    if (call.getOpcode() === O.INVOKEVIRTUAL && call.owner === loot + 'LootTable'
                            && call.desc === '(' + params + ')' + fastList && next.getOpcode() === O.ASTORE) {
                        roll = call;
                        slot = next.var;
                    }
                    if (call.getOpcode() === O.INVOKEVIRTUAL && call.owner === 'net/minecraftforge/event/entity/player/ItemFishedEvent'
                            && call.name === 'isCanceled' && next.getOpcode() === O.IFEQ) accepted = next.label;
                }
                if (roll === null || accepted === null) return node;
                var first = accepted.getNext();
                while (first !== null && first.getOpcode() < 0) first = first.getNext();
                if (first === null) return node;
                var finish = new L();
                finish.add(new Var(O.ALOAD,0));
                finish.add(new Var(O.ALOAD,slot));
                finish.add(new Call(O.INVOKESTATIC,server,'caught','(' + hook + list + ')V',false));
                method.instructions.insertBefore(first,finish);
                method.instructions.insertBefore(roll,new Var(O.ALOAD,0));
                method.instructions.set(roll,new Call(O.INVOKESTATIC,server,'rollFishing','(L' + loot + 'LootTable;' + params + hook + ')' + fastList,false));
                method.maxStack++;
                return node;
            }
            return node;
        }},
        fishing_junk: {target: {type: 'CLASS', name: 'net.minecraft.world.level.storage.loot.entries.LootTableReference'}, transformer: function(node) {
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (method.desc !== '(' + consumer + context + ')V' || !named(method.name,'createItemStack','m_6948_')) continue;
                var start = new L();
                start.add(new Var(O.ALOAD,1));
                start.add(new Var(O.ALOAD,2));
                start.add(new Var(O.ALOAD,0));
                start.add(new Field(O.GETFIELD,node.name,ASM.mapField('f_79754_'),loc));
                start.add(new Call(O.INVOKESTATIC,server,'watchFishingTable','(' + consumer + context + loc + ')' + consumer,false));
                start.add(new Var(O.ASTORE,1));
                method.instructions.insert(start);
                method.maxStack = Math.max(3,method.maxStack);
            }
            return node;
        }}
    };
}
