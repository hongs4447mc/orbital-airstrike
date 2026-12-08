package eastsmp.orbitalairstrike;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;

import java.util.ArrayList;
import java.util.List;

/** Per-rod settings, stored in the item's custom_data component under "orbitalairstrike". */
public final class AirstrikeConfig {
    public static final String ROOT = "orbitalairstrike";

    public record Effect(String id, int level, int durationSeconds) {}

    public String mob = "";
    public int count = 1;      // mobs per shot
    public int height = 0;     // blocks above the bobber they drop from
    public int spread = 0;     // scatter radius in blocks
    public int interval = 0;   // ticks between mobs (0 = all at once)
    public int scatter = 0;    // 0 = off; otherwise every mob spawns at a random moment within this many ticks
    public final List<Effect> effects = new ArrayList<>();

    public static AirstrikeConfig read(ItemStack stack) {
        AirstrikeConfig cfg = new AirstrikeConfig();
        NbtComponent comp = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (comp == null) return cfg;
        NbtCompound root = comp.copyNbt().getCompoundOrEmpty(ROOT);
        cfg.mob = root.getString("mob", "");
        cfg.count = root.getInt("count", 1);
        cfg.height = root.getInt("height", 0);
        cfg.spread = root.getInt("spread", 0);
        cfg.interval = root.getInt("interval", 0);
        cfg.scatter = root.getInt("scatter", 0);
        NbtList list = root.getListOrEmpty("effects");
        for (int i = 0; i < list.size(); i++) {
            NbtCompound e = list.getCompoundOrEmpty(i);
            cfg.effects.add(new Effect(e.getString("id", ""), e.getInt("level", 1), e.getInt("duration", 30)));
        }
        return cfg;
    }

    public void write(ItemStack stack) {
        NbtComponent comp = stack.get(DataComponentTypes.CUSTOM_DATA);
        NbtCompound all = comp == null ? new NbtCompound() : comp.copyNbt();
        NbtCompound root = new NbtCompound();
        root.putString("mob", mob);
        root.putInt("count", count);
        root.putInt("height", height);
        root.putInt("spread", spread);
        root.putInt("interval", interval);
        root.putInt("scatter", scatter);
        NbtList list = new NbtList();
        for (Effect e : effects) {
            NbtCompound c = new NbtCompound();
            c.putString("id", e.id());
            c.putInt("level", e.level());
            c.putInt("duration", e.durationSeconds());
            list.add((NbtElement) c);
        }
        root.put("effects", list);
        all.put(ROOT, root);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(all));
    }
}
