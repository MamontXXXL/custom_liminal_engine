package com.liminal.engine.client.mixin;

import com.liminal.engine.LiminalPackSource;
import com.mojang.datafixers.util.Pair;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.server.packs.repository.PackRepository;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;

/** Показывает паки Liminal на экране «Датапаки» при создании мира, чтобы их можно было включить. */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {
    @Shadow
    private PackRepository tempDataPackRepository;

    @Inject(method = "getDataPackSelectionSettings",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/repository/PackRepository;reload()V", shift = At.Shift.BEFORE))
    private void liminal$addPacks(CallbackInfoReturnable<Pair<File, PackRepository>> cir) {
        this.tempDataPackRepository.sources.add(LiminalPackSource.DATA);
    }
}
