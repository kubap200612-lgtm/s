package pl.creators.autokuznia.mixin;

import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(InGameHud.class)
public interface InGameHudAccessor {
    @Accessor("overlayMessage")
    Text autokuznia$getOverlayMessage();

    @Accessor("overlayRemaining")
    int autokuznia$getOverlayRemaining();

    @Accessor("title")
    Text autokuznia$getTitle();

    @Accessor("subtitle")
    Text autokuznia$getSubtitle();

    @Accessor("titleRemainTicks")
    int autokuznia$getTitleRemainTicks();
}
