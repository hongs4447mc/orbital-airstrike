package eastsmp.orbitalairstrike.mixin;

import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.item.ItemGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CreativeInventoryScreen.class)
public interface CreativeScreenAccessor {
    @Accessor("selectedTab")
    static ItemGroup orbital$getSelectedTab() {
        throw new AssertionError();
    }
}
