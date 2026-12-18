function initializeCoreMod() {
    var ASM = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var O = Java.type('org.objectweb.asm.Opcodes');
    var Insn = Java.type('org.objectweb.asm.tree.InsnNode');
    var List = Java.type('org.objectweb.asm.tree.InsnList');
    var Var = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var Field = Java.type('org.objectweb.asm.tree.FieldInsnNode');
    var Jump = Java.type('org.objectweb.asm.tree.JumpInsnNode');
    var Label = Java.type('org.objectweb.asm.tree.LabelNode');
    var Frame = Java.type('org.objectweb.asm.tree.FrameNode');
    var Method = Java.type('org.objectweb.asm.tree.MethodNode');
    var hook = 'ru/pasha/adaptationwheel/server/CreateMovement';
    var entity = 'net/minecraft/world/entity/Entity';
    var level = 'Lnet/minecraft/world/level/Level;';
    var pos = 'Lnet/minecraft/core/BlockPos;';
    var state = 'Lnet/minecraft/world/level/block/state/BlockState;';
    var context = 'Lnet/minecraft/world/phys/shapes/CollisionContext;';
    var shape = 'Lnet/minecraft/world/phys/shapes/VoxelShape;';
    var velocity = 'Lnet/minecraft/world/phys/Vec3;';
    var escape = '(L' + entity + ';)Z';
    var crusher = 'com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlock';
    var controller = crusher + 'Entity';
    var fan = 'com.simibubi.create.content.kinetics.fan.AirCurrent';

    function named(actual, official, srg) {
        return actual === official || actual === srg || actual === ASM.mapMethod(srg);
    }

    return {
        create_airflow: { target: {type: 'CLASS', name: fan}, transformer: function(node) {
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (method.name !== 'tickAffectedEntities' || method.desc !== '(' + level + ')V') continue;
                var speedSlot = -1;
                var code = method.instructions.toArray();
                for (var j = 0; j < code.length; j++) {
                    var call = code[j];
                    if (call.getOpcode() === O.INVOKEINTERFACE && call.name === 'getSpeed' && call.desc === '()F'
                            && call.owner === 'com/simibubi/create/content/kinetics/fan/IAirCurrentSource'
                            && j + 2 < code.length && code[j + 1].getOpcode() === O.INVOKESTATIC
                            && code[j + 1].owner === 'java/lang/Math' && code[j + 1].name === 'abs'
                            && code[j + 2].getOpcode() === O.FSTORE) {
                        speedSlot = code[j + 2].var;
                    }
                    if (speedSlot < 0 || call.getOpcode() !== O.INVOKEVIRTUAL || call.owner !== entity
                            || call.desc !== '(' + velocity + ')V' || !named(call.name, 'setDeltaMovement', 'm_20256_')) continue;
                    method.instructions.insertBefore(call, new Var(O.FLOAD, speedSlot));
                    method.instructions.set(call, new Call(O.INVOKESTATIC, hook, 'airflow', '(L' + entity + ';' + velocity + 'F)V', false));
                    method.maxStack++;
                    return node;
                }
            }
            return node;
        }},
        create_crusher_block: { target: {type: 'CLASS', name: crusher}, transformer: function(node) {
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (method.name === 'checkEntityForProcessing' && method.desc === '(' + level + pos + 'L' + entity + ';)V') {
                    var guard = new List();
                    var resume = new Label();
                    guard.add(new Var(O.ALOAD, 3));
                    guard.add(new Call(O.INVOKESTATIC, hook, 'canEscapeCrusher', escape, false));
                    guard.add(new Jump(O.IFEQ, resume));
                    guard.add(new Insn(O.RETURN));
                    guard.add(resume);
                    guard.add(new Frame(O.F_SAME, 0, null, 0, null));
                    method.instructions.insert(guard);
                    method.maxStack = Math.max(method.maxStack, 1);
                }
                if (!named(method.name, 'getCollisionShape', 'm_5939_')
                        || method.desc !== '(' + state + 'Lnet/minecraft/world/level/BlockGetter;' + pos + context + ')' + shape) continue;
                var code = method.instructions.toArray();
                for (var j = 0; j < code.length; j++) {
                    if (code[j].getOpcode() !== O.ARETURN) continue;
                    var filter = new List();
                    filter.add(new Var(O.ALOAD, 1));
                    filter.add(new Var(O.ALOAD, 3));
                    filter.add(new Var(O.ALOAD, 4));
                    filter.add(new Call(O.INVOKESTATIC, hook, 'crusherExitShape', '(' + shape + state + pos + context + ')' + shape, false));
                    method.instructions.insertBefore(code[j], filter);
                }
                method.maxStack = Math.max(method.maxStack, 4);
            }
            return node;
        }},
        create_crusher_controller: { target: {type: 'CLASS', name: controller}, transformer: function(node) {
            var clear = false;
            var processing = false;
            for (var i = 0; i < node.fields.size(); i++) {
                var field = node.fields.get(i);
                if (field.name === 'processingEntity' && field.desc === 'L' + entity + ';') processing = true;
            }
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (method.name === 'clear' && method.desc === '()V') clear = true;
            }
            if (!clear || !processing) return node;
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (method.name !== 'tick' || method.desc !== '()V') continue;
                var code = method.instructions.toArray();
                for (var j = 0; j < code.length; j++) {
                    var call = code[j];
                    if (call.getOpcode() !== O.INVOKEVIRTUAL || call.owner !== node.name
                            || call.name !== 'isOccupied' || call.desc !== '()Z') continue;
                    // This point is after Create reloads the captured entity by UUID.
                    var name = 'adaptationwheel$occupiedAfterEscape';
                    var guard = new Method(O.ACC_PRIVATE | O.ACC_SYNTHETIC, name, '()Z', null, null);
                    var resume = new Label();
                    guard.instructions.add(new Var(O.ALOAD, 0));
                    guard.instructions.add(new Field(O.GETFIELD, node.name, 'processingEntity', 'L' + entity + ';'));
                    guard.instructions.add(new Call(O.INVOKESTATIC, hook, 'canEscapeCrusher', escape, false));
                    guard.instructions.add(new Jump(O.IFEQ, resume));
                    guard.instructions.add(new Var(O.ALOAD, 0));
                    guard.instructions.add(new Call(O.INVOKEVIRTUAL, node.name, 'clear', '()V', false));
                    guard.instructions.add(new Var(O.ALOAD, 0));
                    guard.instructions.add(new Call(O.INVOKEVIRTUAL, node.name, ASM.mapMethod('m_6596_'), '()V', false));
                    guard.instructions.add(resume);
                    guard.instructions.add(new Frame(O.F_SAME, 0, null, 0, null));
                    guard.instructions.add(new Var(O.ALOAD, 0));
                    guard.instructions.add(new Call(O.INVOKEVIRTUAL, node.name, 'isOccupied', '()Z', false));
                    guard.instructions.add(new Insn(O.IRETURN));
                    guard.maxStack = 1;
                    guard.maxLocals = 1;
                    node.methods.add(guard);
                    method.instructions.set(call, new Call(O.INVOKESPECIAL, node.name, name, '()Z', false));
                    return node;
                }
            }
            return node;
        }}
    };
}
