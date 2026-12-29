package caldoris.parlor;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.List;

public record LockPayload(List<String> disabled) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<LockPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("parlor", "feature_lock"));

    public static final StreamCodec<RegistryFriendlyByteBuf, LockPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), LockPayload::disabled, LockPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
