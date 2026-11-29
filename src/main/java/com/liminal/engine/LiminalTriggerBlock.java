package com.liminal.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/**
 * Блок-триггер (type "trigger"): полный блок без коллизии. Когда игрок входит в него, выполняются действия
 * из JSON блока (actions). Выполняет их класс Triggers.
 */
public class LiminalTriggerBlock extends Block {
    /** do: что сделать; text: текст (для message/actionbar); sound: id звука (для play_sound). */
    public record Action(String type, String text, String sound) {
    }

    private final List<Action> actions;

    public LiminalTriggerBlock(Properties properties, List<Action> actions) {
        super(properties);
        this.actions = actions;
    }

    public List<Action> actions() {
        return actions;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }
}
