package ru.pasha.adaptationwheel.net;

import net.minecraft.network.FriendlyByteBuf;

/** One server-measured health interval for the wearer's combat journal. Damage is in HP. */
public record GuardHit(String sourceKey, String attackerType, String protectionKey,
                       int stage, int percent, float healthLoss, int contacts) {
    public GuardHit {
        sourceKey = boundedKey(sourceKey);
        attackerType = boundedKey(attackerType);
        protectionKey = boundedKey(protectionKey);
        if (stage < 0 || stage > 5 || percent < 0 || percent > 100 || contacts < 1)
            throw new IllegalArgumentException("Invalid guard hit");
        if (!Float.isFinite(healthLoss) || healthLoss < 0) healthLoss = -1;
    }

    private static String boundedKey(String key) {
        return key != null && key.length() <= 256 ? key : "";
    }

    void encode(FriendlyByteBuf buf) {
        buf.writeUtf(sourceKey, 256);
        buf.writeUtf(attackerType, 256);
        buf.writeUtf(protectionKey, 256);
        buf.writeByte(stage);
        buf.writeByte(percent);
        buf.writeFloat(healthLoss);
        buf.writeVarInt(contacts);
    }

    static GuardHit decode(FriendlyByteBuf buf) {
        return new GuardHit(buf.readUtf(256), buf.readUtf(256), buf.readUtf(256),
                buf.readUnsignedByte(), buf.readUnsignedByte(), buf.readFloat(), buf.readVarInt());
    }
}
