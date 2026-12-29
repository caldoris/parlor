package caldoris.parlor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

final class GameSounds {
    private GameSounds() {
    }

    static void play(String id, float pitch, float volume) {
        Identifier ident = Identifier.tryParse(id);
        if (ident == null) return;
        SoundEvent event = SoundEvent.createVariableRangeEvent(ident);
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
    }
}
