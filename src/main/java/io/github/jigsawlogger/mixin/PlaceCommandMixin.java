package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.JigsawLogManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.commands.PlaceCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Publishes successful /place template placements to the in-world debugger. */
@Mixin(PlaceCommand.class)
public abstract class PlaceCommandMixin {
    @Inject(method = "placeTemplate", at = @At("RETURN"))
    private static void jigsawlogger$recordPlacedTemplate(
            CommandSourceStack source,
            Identifier templateId,
            BlockPos origin,
            Rotation rotation,
            Mirror mirror,
            float integrity,
            int seed,
            boolean strict,
            CallbackInfoReturnable<Integer> cir
    ) {
        ServerLevel level = source.getLevel();
        StructurePlaceSettings settings = new StructurePlaceSettings()
                .setMirror(mirror)
                .setRotation(rotation)
                .setKnownShape(strict);

        level.getStructureManager().get(templateId).ifPresent(template ->
                JigsawLogManager.recordPlacedTemplate(
                        level,
                        templateId.toString(),
                        template.getBoundingBox(settings, origin)
                )
        );
    }
}
