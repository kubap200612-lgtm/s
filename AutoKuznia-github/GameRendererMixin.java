package pl.creators.autokuznia.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.creators.autokuznia.AutoKuzniaClient;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void autokuznia$afterRender(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci) {
        AutoKuzniaClient.PIXELS.onFrameEnd(MinecraftClient.getInstance());
    }
}
