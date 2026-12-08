package eastsmp.orbitalairstrike.client;

import eastsmp.orbitalairstrike.mixin.CreativeScreenAccessor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.item.ItemGroup;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Client-only part: a creative tab whose slots hold your saved commands. Click one to run it,
 * "+" saves a new one, "-" toggles delete mode.
 */
public class OrbitalAirstrikeClient implements ClientModInitializer {
    private static final int COLS = 9;
    private static final int ROWS = 5;
    private static final int SLOTS = COLS * ROWS;

    private static ItemGroup tab;

    @Override
    public void onInitializeClient() {
        tab = Registry.register(Registries.ITEM_GROUP, Identifier.of("orbitalairstrike", "rods"),
                FabricItemGroup.builder()
                        .displayName(Text.literal("Orbital Airstrike Cannon"))
                        .icon(() -> new ItemStack(Items.FISHING_ROD))
                        .entries((context, entries) -> entries.add(Items.FISHING_ROD))
                        .build());

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!(screen instanceof CreativeInventoryScreen)) return;
            List<ButtonWidget> grid = new ArrayList<>();
            boolean[] deleteMode = { false };
            populate(client, screen, grid, deleteMode);
            // Slots are drawn after widgets, so draw the buttons again on top of the slots.
            ScreenEvents.afterRender(screen).register((s, context, mouseX, mouseY, delta) -> {
                for (ButtonWidget b : grid) {
                    if (b.visible) b.render(context, mouseX, mouseY, delta);
                }
            });
            boolean[] last = { CreativeScreenAccessor.orbital$getSelectedTab() == tab };
            ScreenEvents.afterTick(screen).register(s -> {
                boolean on = CreativeScreenAccessor.orbital$getSelectedTab() == tab;
                if (on == last[0]) return; // nothing changed: skip touching the buttons
                last[0] = on;
                for (ButtonWidget b : grid) {
                    b.visible = on;
                    b.active = on;
                }
            });
        });
    }

    /** (Re)builds the saved-command buttons, the "+" and the "-" in the creative grid. */
    private static void populate(MinecraftClient client, Screen screen, List<ButtonWidget> grid, boolean[] deleteMode) {
        List<ClickableWidget> widgets = Screens.getButtons(screen);
        widgets.removeAll(grid);
        grid.clear();

        // Creative panel is 195x136 and centered; the first grid slot sits at (9, 18).
        int left = (screen.width - 195) / 2;
        int top = (screen.height - 136) / 2;

        List<SavedAirstrikes.Entry> saved = SavedAirstrikes.all();
        if (saved.isEmpty()) deleteMode[0] = false;
        int shown = Math.min(saved.size(), SLOTS);

        for (int i = 0; i < shown; i++) {
            SavedAirstrikes.Entry e = saved.get(i);
            int index = i;
            Text label = Text.literal(shortLabel(e.name));
            if (deleteMode[0]) label = label.copy().formatted(Formatting.RED);
            ButtonWidget b = ButtonWidget.builder(label, btn -> {
                if (deleteMode[0]) {
                    SavedAirstrikes.remove(index);
                    populate(client, screen, grid, deleteMode);
                } else {
                    SavedAirstrikes.run(client, e.command);
                }
            }).dimensions(slotX(left, i), slotY(top, i), 18, 18).build();
            b.setTooltip(Tooltip.of(Text.literal(e.name)
                    .append(Text.literal("\n/" + e.command).formatted(Formatting.GRAY))
                    .append(Text.literal(deleteMode[0] ? "\nClick to delete" : "\nClick to give").formatted(Formatting.YELLOW))));
            grid.add(b);
        }

        if (shown < SLOTS) {
            ButtonWidget plus = ButtonWidget.builder(Text.literal("+"), b -> client.setScreen(new AirstrikePasteScreen(screen)))
                    .dimensions(slotX(left, shown), slotY(top, shown), 18, 18).build();
            plus.setTooltip(Tooltip.of(Text.literal("Save a new /orbitalairstrike command")));
            grid.add(plus);
        }

        if (shown > 0 && shown + 1 < SLOTS) {
            Text minusLabel = Text.literal("-");
            if (deleteMode[0]) minusLabel = minusLabel.copy().formatted(Formatting.RED);
            ButtonWidget minus = ButtonWidget.builder(minusLabel, b -> {
                deleteMode[0] = !deleteMode[0];
                populate(client, screen, grid, deleteMode);
            }).dimensions(slotX(left, shown + 1), slotY(top, shown + 1), 18, 18).build();
            minus.setTooltip(Tooltip.of(Text.literal(deleteMode[0] ? "Delete mode ON (click to turn off)" : "Delete mode: click a command to remove it")));
            grid.add(minus);
        }

        boolean on = CreativeScreenAccessor.orbital$getSelectedTab() == tab;
        for (ButtonWidget b : grid) {
            b.visible = on;
            b.active = on;
        }
        widgets.addAll(grid);
    }

    private static int slotX(int left, int index) {
        return left + 9 + (index % COLS) * 18;
    }

    private static int slotY(int top, int index) {
        return top + 18 + (index / COLS) * 18;
    }

    private static String shortLabel(String name) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) return "?";
        return n.length() <= 2 ? n : n.substring(0, 2);
    }
}
