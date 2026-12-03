package check.mixin;

import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The requested volume and pitch of a sound before its sound file is resolved. */
@Mixin(AbstractSoundInstance.class)
public interface SoundLevels {
    @Accessor("volume")
    float course$volume();

    @Accessor("pitch")
    float course$pitch();
}
