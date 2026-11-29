package com.liminal.engine;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;

import net.fabricmc.api.ModInitializer;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class CustomLiminalEngine implements ModInitializer {
	public static final String MOD_ID = "custom_liminal_engine";

	// This logger is used to write text to the console and the log file.
	// It is considered best practice to use your mod id as the logger's name.
	// That way, it's clear which mod wrote info, warnings, and errors.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		// This code runs as soon as Minecraft is in a mod-load-ready state.
		// However, some things (like resources) may still be uninitialized.
		// Proceed with mild caution.
		LiminalCommands.register();
		ContentLoader.register();
		WorldPacks.register();
		Portals.register();
		Music.register();
		Triggers.register();
		WandHandler.register();
       Registry.register(BuiltInRegistries.CHUNK_GENERATOR, id("level"), LiminalGenerator.CODEC);
       ServerLifecycleEvents.SERVER_STARTING.register(LevelManager::onServerStart);
       ServerLifecycleEvents.SERVER_STOPPING.register(server -> LevelManager.onServerStop());
       ServerTickEvents.END_SERVER_TICK.register(server -> {
           // раз в минуту сохраняем раскладку уровней
           if (server.getTickCount() % 1200 == 0) {
               LevelManager.saveAll();
           }
       });
		LOGGER.info("Hello Fabric world!");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
