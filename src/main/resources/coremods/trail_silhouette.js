function initializeCoreMod() {
    var O = Java.type('org.objectweb.asm.Opcodes');
    var ASM = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var List = Java.type('org.objectweb.asm.tree.InsnList');
    var Var = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var entity = 'Lnet/minecraft/world/entity/LivingEntity;';
    var pose = 'Lcom/mojang/blaze3d/vertex/PoseStack;';
    var buffers = 'Lnet/minecraft/client/renderer/MultiBufferSource;';
    var renderer = 'net.minecraft.client.renderer.entity.LivingEntityRenderer';
    function named(actual, official, srg) {
        return actual === official || actual === srg || actual === ASM.mapMethod(srg);
    }

    return {
        trail_silhouette_render: {target: {type: 'CLASS', name: renderer}, transformer: function(node) {
            for (var i = 0; i < node.methods.size(); i++) {
                var method = node.methods.get(i);
                if (!named(method.name,'render','m_7392_') || method.desc !== '(' + entity + 'FF' + pose + buffers + 'I)V') continue;
                var code = method.instructions.toArray();
                for (var j = 0; j < code.length; j++) {
                    var call = code[j];
                    if (call.getOpcode() !== O.INVOKEVIRTUAL || call.owner !== node.name
                            || call.desc !== '(' + entity + ')Z' || !named(call.name,'isBodyVisible','m_5933_')) continue;
                    // Change the renderer's per-viewer decision without modifying the entity's visibility flag.
                    var reveal = new List();
                    reveal.add(new Var(O.ALOAD,1));
                    reveal.add(new Call(O.INVOKESTATIC,'ru/pasha/adaptationwheel/client/TrailClient','revealBody',
                            '(Z' + entity + ')Z',false));
                    method.instructions.insert(call,reveal);
                    method.maxStack = Math.max(method.maxStack,2);
                    return node;
                }
            }
            return node;
        }}
    };
}
