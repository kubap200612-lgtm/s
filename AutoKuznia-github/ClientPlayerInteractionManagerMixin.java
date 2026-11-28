package pl.creators.autokuznia.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.screen.slot.SlotActionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.creators.autokuznia.AutoKuzniaClient;

@Mixin(ClientPlayerInteractionManager.class)
public class ClientPlayerInteractionManagerMixin {
    @Inject(method = "clickSlot", at = @At("HEAD"))
    private void autokuznia$onClickSlot(int syncId, int slotId, int button, SlotActionType actionType,
                                        PlayerEntity player, CallbackInfo ci) {
        AutoKuzniaClient.onSlotClick(player, slotId);
    }
}
