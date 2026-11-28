package com.liminal.engine;

import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

/** ВРЕМЕННО (этап 2): один зашитый блок для проверки, что ресурсы пака доходят до клиента. */
public final class TrialContent {
    private TrialContent() {
    }

    public static void register() {
        Identifier id = Identifier.fromNamespaceAndPath("backrooms", "l_0_wallpaper");

        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, id);
        Block block = Registry.register(BuiltInRegistries.BLOCK, blockKey,
            new Block(BlockBehaviour.Properties.of().setId(blockKey).strength(1.0f, 3.0f)));

        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id);
        Item item = Registry.register(BuiltInRegistries.ITEM, itemKey,
            new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));

        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.BUILDING_BLOCKS)
            .register(entries -> entries.accept(item));

        CustomLiminalEngine.LOGGER.info("TrialContent: зарегистрирован {}", id);
    }
}
