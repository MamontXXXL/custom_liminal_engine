package com.liminal.engine.mixin;

import com.liminal.engine.LiminalPackSource;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.LinkedHashSet;
import java.util.Set;

/** Добавляет датапаки Liminal в серверный репозиторий паков (так же делает Fabric API). */
@Mixin(PackRepository.class)
public abstract class PackRepositoryMixin {
    @Shadow
    @Final
    @Mutable
    public Set<RepositorySource> sources;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void liminal$construct(RepositorySource[] providers, CallbackInfo ci) {
        this.sources = new LinkedHashSet<>(this.sources);
        boolean server = false;
        for (RepositorySource source : this.sources) {
            if (source instanceof FolderRepositorySource folder
                && (folder.packSource == PackSource.WORLD || folder.packSource == PackSource.SERVER)) {
                server = true;
                break;
            }
        }
        if (server) {
            this.sources.add(LiminalPackSource.DATA);
        }
    }
}
