package com.liminal.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Блок-портал из пака (type "portal"): полный блок без коллизии, войдёшь в него и тебя перенесёт на уровень.
 * Переносит класс Portals (раз в тик проверяет, стоит ли игрок в таком блоке).
 * target в JSON блока: имя пака с уровнем (например "test") или слот "level_1".."level_4".
 */
public class LiminalPortalBlock extends Block {
    private final String target;

    public LiminalPortalBlock(Properties properties, String target) {
        super(properties);
        this.target = target;
    }

    public String target() {
        return target;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }
}
