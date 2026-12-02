package com.liminal.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Простой полный блок из пака. С "collision": false сквозь него можно проходить. */
public class LiminalBlock extends Block {
    private final boolean collide;

    public LiminalBlock(Properties properties, boolean collide) {
        super(properties);
        this.collide = collide;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return collide ? super.getCollisionShape(state, level, pos, context) : Shapes.empty();
    }
}
