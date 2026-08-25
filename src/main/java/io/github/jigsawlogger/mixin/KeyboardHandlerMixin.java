package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.client.JigsawDebugController;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minecraft 26.2 raw keyboard hook for the in-world debugger toggle.
 *
 * Vanilla 26.2 signature:
 *   KeyboardHandler.keyPress(long handle, int action, KeyEvent event)
 *
 * We use KeyEvent.modifiers() directly and avoid a Fabric API key-mapping
 * dependency. Alt+J no longer opens a Screen.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void jigsawlogger$toggleWorldDebugger(long handle, int action, KeyEvent event, CallbackInfo ci) {
        boolean altKey = event.key() == GLFW.GLFW_KEY_LEFT_ALT
                || event.key() == GLFW.GLFW_KEY_RIGHT_ALT;
        if (altKey && JigsawDebugController.isActive()) {
            if (action == GLFW.GLFW_PRESS) {
                JigsawDebugController.setModePickerOpen(Minecraft.getInstance(), true);
            } else if (action == GLFW.GLFW_RELEASE) {
                JigsawDebugController.setModePickerOpen(Minecraft.getInstance(), false);
            }
            return;
        }

        if (action != GLFW.GLFW_PRESS) {
            return;
        }
        if (event.key() != GLFW.GLFW_KEY_J) {
            return;
        }
        if ((event.modifiers() & GLFW.GLFW_MOD_ALT) == 0) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (!JigsawDebugController.isActive() && (minecraft.level == null || minecraft.player == null)) {
            return;
        }

        JigsawDebugController.toggle(minecraft);
        if (JigsawDebugController.isActive()) {
            JigsawDebugController.setModePickerOpen(minecraft, true);
        }
        ci.cancel();
    }
}
