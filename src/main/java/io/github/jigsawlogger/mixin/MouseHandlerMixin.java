package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.client.JigsawDebugController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Intercepts only in-world left-button presses while Alt+J debug is active. */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void jigsawlogger$pinNbtAndCancelAttack(
            long window,
            MouseButtonInfo buttonInfo,
            int action,
            CallbackInfo ci
    ) {
        if (action != GLFW.GLFW_PRESS || buttonInfo.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() != null || minecraft.gui.overlay() != null) {
            return;
        }

        if (JigsawDebugController.handleLeftClick(minecraft)) {
            ci.cancel();
        }
    }
}
