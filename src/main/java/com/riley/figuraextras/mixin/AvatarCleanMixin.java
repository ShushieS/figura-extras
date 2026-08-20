package com.riley.figuraextras.mixin;

import com.riley.figuraextras.video.VideoPlayer;
import org.figuramc.figura.avatar.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Avatar.class)
public class AvatarCleanMixin {

    @Inject(method = "clean", at = @At("HEAD"))
    private void closeVideoPlayers(CallbackInfo ci) {
        Avatar self = (Avatar) (Object) this;
        if (self.isHost) {
            VideoPlayer.closeAll();
        }
    }
}
