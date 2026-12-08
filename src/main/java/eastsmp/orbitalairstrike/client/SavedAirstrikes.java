package eastsmp.orbitalairstrike.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Client-side list of named commands, saved to config/orbitalairstrike-saved.json. */
public final class SavedAirstrikes {
    public static final class Entry {
        public String name;
        public String command;

        public Entry(String name, String command) {
            this.name = name;
            this.command = command;
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type LIST_TYPE = new TypeToken<List<Entry>>() { }.getType();
    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static boolean loaded;

    private SavedAirstrikes() { }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("orbitalairstrike-saved.json");
    }

    /** Config file from before the rename; read once if the new file does not exist yet. */
    private static Path oldFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("hongsmobrods-saved.json");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        try {
            Path f = Files.exists(file()) ? file() : oldFile();
            if (Files.exists(f)) {
                List<Entry> read = GSON.fromJson(Files.readString(f), LIST_TYPE);
                if (read != null) {
                    for (Entry e : read) {
                        if (e != null && e.command != null && !e.command.isBlank()) {
                            ENTRIES.add(new Entry(e.name == null ? "" : e.name, normalize(e.command)));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Bad or unreadable file: start with an empty list.
        }
    }

    private static void save() {
        try {
            Files.writeString(file(), GSON.toJson(ENTRIES, LIST_TYPE));
        } catch (Exception ignored) {
        }
    }

    public static List<Entry> all() {
        load();
        return ENTRIES;
    }

    public static void add(String name, String command) {
        load();
        ENTRIES.add(new Entry(name, normalize(command)));
        save();
    }

    public static void remove(int index) {
        load();
        if (index >= 0 && index < ENTRIES.size()) {
            ENTRIES.remove(index);
            save();
        }
    }

    /** Accepts a full command, "give ...", or just the arguments; returns it without the leading slash. */
    public static String normalize(String text) {
        String cmd = text.trim();
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        String lower = cmd.toLowerCase(Locale.ROOT);
        if (lower.startsWith("mobrod ")) { // old command name from before the rename
            cmd = "orbitalairstrike " + cmd.substring(7);
            lower = cmd.toLowerCase(Locale.ROOT);
        }
        if (!lower.startsWith("orbitalairstrike ")) {
            cmd = lower.startsWith("give ") ? "orbitalairstrike " + cmd : "orbitalairstrike give " + cmd;
        }
        return cmd;
    }

    /** Sends the command to the server as the player. */
    public static void run(MinecraftClient client, String command) {
        if (client != null && client.player != null) {
            client.player.networkHandler.sendChatCommand(command);
        }
    }
}
