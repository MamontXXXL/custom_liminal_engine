package com.liminal.engine;

import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Творческая вкладка «Liminal Engine»: предметы всех паков, перед предметами каждого пака заголовок.
 * Заголовок это переименованная бумага в начале ряда, остальные ячейки ряда занимают невидимые прокладки.
 */
public final class LiminalTab {
    private static final int ROW = 9;

    public record PackItems(String title, List<Item> items) {
    }

    private LiminalTab() {
    }

    private static Item registerItem(String name) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, CustomLiminalEngine.id(name));
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(new Item.Properties().setId(key)));
    }

    /** Вызывать после регистрации блоков всех паков. */
    public static void register(List<PackItems> packs) {
        Item logo = registerItem("cle_logo");
        Item header = registerItem("pack_header");
        Item spacer = registerItem("pack_spacer");

        ResourceKey<CreativeModeTab> tabKey =
            ResourceKey.create(Registries.CREATIVE_MODE_TAB, CustomLiminalEngine.id("liminal"));
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, tabKey, FabricItemGroup.builder()
            .title(Component.literal("Liminal Engine"))
            .icon(() -> new ItemStack(logo))
            .displayItems((params, output) -> {
                int uniq = 0;
                for (PackItems pack : packs) {
                    ItemStack title = new ItemStack(header);
                    title.set(DataComponents.CUSTOM_NAME,
                        Component.literal("── " + pack.title() + " ──").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
                    output.accept(title, CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
                    for (int i = 1; i < ROW; i++) {
                        output.accept(blank(spacer, ++uniq), CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
                    }
                    for (Item item : pack.items()) {
                        output.accept(new ItemStack(item));
                    }
                    int rest = pack.items().size() % ROW;
                    if (rest != 0) {
                        for (int i = rest; i < ROW; i++) {
                            output.accept(blank(spacer, ++uniq), CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
                        }
                    }
                }
            })
            .build());
    }

    /** Прокладка: имя из разного числа пробелов, чтобы вкладка не склеила одинаковые стеки. */
    private static ItemStack blank(Item spacer, int n) {
        ItemStack stack = new ItemStack(spacer);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(" ".repeat(n)));
        return stack;
    }
}
