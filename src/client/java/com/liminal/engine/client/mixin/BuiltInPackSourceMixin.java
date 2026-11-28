package com.liminal.engine.client.mixin;

import com.liminal.engine.LiminalPackSource;
import net.minecraft.client.resources.ClientPackSource;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.BuiltInPackSource;
import net.minecraft.server.packs.repository.Pack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/** Добавляет папки паков Liminal в список ресурс-паков клиента (так же делает Fabric API для модов). */
@Mixin(BuiltInPackSource.class)
public class BuiltInPackSourceMixin {
    @Inject(method = "loadPacks", at = @At("RETURN"))
    private void liminal$addPacks(Consumer<Pack> consumer, CallbackInfo ci) {
        if ((Object) this instanceof ClientPackSource) {
            LiminalPackSource.load(PackType.CLIENT_RESOURCES, consumer);
        }
    }
}
