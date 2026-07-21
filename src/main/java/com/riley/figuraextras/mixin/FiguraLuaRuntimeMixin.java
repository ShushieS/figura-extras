package com.riley.figuraextras.mixin;

import com.riley.figuraextras.lua.FiguraLuajavaLib;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.lua.FiguraLuaRuntime;
import org.luaj.vm2.Globals;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

@Mixin(FiguraLuaRuntime.class)
public class FiguraLuaRuntimeMixin {

    @Shadow
    @Final
    private Globals userGlobals;

    @Inject(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lorg/luaj/vm2/compiler/LuaC;install(Lorg/luaj/vm2/Globals;)V",
            shift = At.Shift.BEFORE
        )
    )
    private void addLuajavaLib(Avatar avatar, Map<String, String> scripts, CallbackInfo ci) {
        if (avatar.isHost) {
            userGlobals.load(new FiguraLuajavaLib());
        }
    }
}