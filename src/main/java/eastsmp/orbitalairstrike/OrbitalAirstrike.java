package eastsmp.orbitalairstrike;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.util.math.Box;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.IdentifierArgumentType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.util.Formatting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

public class OrbitalAirstrike implements ModInitializer {
    public static final String MOD_ID = "orbitalairstrike";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    /** Your 8-ring pattern (ring 1 = middle). Big, small, big, small... */
    private static final int[] RING_TABLE = {180, 60, 170, 70, 160, 80, 150, 130};

    /** Share of the mobs for ring k (1 = middle). A radius of exactly 8 uses the table; other radii keep the same big/small swing. */
    private static int ringWeight(int k, int rings) {
        if (rings == RING_TABLE.length) return RING_TABLE[k - 1];
        if (k % 2 == 1) return Math.max(180 - 10 * ((k - 1) / 2), 40);   // big rings: 180, 170, 160, ... (floor 40)
        return Math.min(60 + 10 * (k / 2 - 1), 120);                      // small rings: 60, 70, 80, ... (cap 120)
    }

    /**
     * Lays count mobs out on spread concentric rings, one ring per block: ring k sits k blocks from the target.
     * Each ring gets its weight's share of the mobs (rounded so the total is always exactly count) and the mobs are
     * evenly spaced around it. 1000 mobs on a radius of 8 = 180, 60, 170, 70, 160, 80, 150, 130.
     */
    private static double[][] ringOffsets(int count, int spread) {
        double[] xs = new double[count], zs = new double[count];
        if (spread <= 0 || count <= 0) return new double[][]{xs, zs};
        int rings = spread;
        int total = 0;
        for (int k = 1; k <= rings; k++) total += ringWeight(k, rings);
        int[] n = new int[rings];
        double[] rem = new double[rings];
        int given = 0;
        for (int k = 0; k < rings; k++) {
            double exact = (double) count * ringWeight(k + 1, rings) / total;
            n[k] = (int) Math.floor(exact); rem[k] = exact - n[k]; given += n[k];
        }
        for (; given < count; given++) {                       // largest-remainder rounding
            int best = 0;
            for (int k = 1; k < rings; k++) if (rem[k] > rem[best]) best = k;
            n[best]++; rem[best] = -1;
        }
        int idx = 0;
        for (int k = 0; k < rings && idx < count; k++) {
            double radius = k + 1;                              // every 1 block = 1 ring
            for (int i = 0; i < n[k] && idx < count; i++, idx++) {
                double ang = 2 * Math.PI * i / n[k] + k * 0.7;  // rings are rotated so they do not line up
                xs[idx] = Math.cos(ang) * radius; zs[idx] = Math.sin(ang) * radius;
            }
        }
        return new double[][]{xs, zs};
    }

    /** An active cannon volley: spawns cfg.count mobs around a target. */
    private static final class Launch {
        final AirstrikeConfig cfg; final ServerWorld world; final Vec3d pos; final ServerPlayerEntity owner;
        final EntityType<?> type;                                   // resolved once, not once per mob
        final List<StatusEffectInstance> effects = new ArrayList<>(); // templates, copied per mob
        final double topY;
        final Volley volley;                                          // all-at-once mode: detonate the whole volley together
        final double[] ringX, ringZ;                                 // precomputed ring position of every mob (index = order spawned)
        final int[] schedule;                                        // scatter mode: mobs to spawn on each tick, picked at random
        int tick = 0, pending = 0;
        int left; int cooldown = 0;
        Launch(AirstrikeConfig c, ServerWorld w, Vec3d p, ServerPlayerEntity o) {
            cfg = c; world = w; pos = p; owner = o; left = c.count;
            volley = new Volley(c.scatter <= 0 && c.interval <= 0);
            Identifier id = Identifier.tryParse(c.mob);
            type = (id != null && Registries.ENTITY_TYPE.containsId(id)) ? Registries.ENTITY_TYPE.get(id) : null;
            for (AirstrikeConfig.Effect ef : c.effects) {
                Identifier eid = Identifier.tryParse(ef.id());
                if (eid == null) continue;
                var opt = Registries.STATUS_EFFECT.getEntry(eid);
                if (opt.isEmpty()) continue;
                effects.add(new StatusEffectInstance(opt.get(), ef.durationSeconds() * 20, ef.level() - 1));
            }
            double[][] rp = ringOffsets(c.count, c.spread);
            ringX = rp[0]; ringZ = rp[1];
            if (c.scatter > 0 && c.spread > 0) {                     // scatter mode: no rings, random spots over the whole radius
                for (int i = 0; i < c.count; i++) {
                    double ang = w.random.nextDouble() * Math.PI * 2;
                    double r = Math.sqrt(w.random.nextDouble()) * c.spread;
                    ringX[i] = Math.cos(ang) * r; ringZ[i] = Math.sin(ang) * r;
                }
            }
            topY = w.getBottomY() + w.getHeight() - 2;
            if (c.scatter > 0) {
                schedule = new int[c.scatter];
                for (int i = 0; i < c.count; i++) schedule[w.random.nextInt(c.scatter)]++;
            } else {
                schedule = null;
            }
        }
    }
    /** Max mobs spawned per tick in scatter mode, so a pile-up of random moments does not freeze the server. */
    private static final int MAX_SPAWNS_PER_TICK = 100;
    /** Fuse (ticks) of TNT while it falls; on landing the fuse is cut to 1 so it explodes right there. */
    private static final int TNT_FALL_FUSE = 6000;
    private static final List<Launch> LAUNCHES = new ArrayList<>();

    /** A rod that just fired: it is removed from the player's hand at the end of the tick (one use only). */
    private static final class Consume {
        final ServerPlayerEntity player; final Hand hand;
        Consume(ServerPlayerEntity p, Hand h) { player = p; hand = h; }
    }
    private static final List<Consume> CONSUME = new ArrayList<>();
    private static final double AIM_RANGE = 300.0;

    /** One all-at-once volley: its mobs wait where they land until everyone is down, then all detonate on the same tick. */
    private static final class Volley {
        final boolean sync; int total = 0, landed = 0, wait = -1; boolean released = false;
        Volley(boolean sync) { this.sync = sync; }
    }
    /** If the last mobs have not landed this many ticks after the first one, the volley goes off anyway. */
    private static final int SYNC_TIMEOUT_TICKS = 20;

    /** A mob dropped from the sky that dies as soon as it touches ground, water, lava or any solid. */
    private static final class Falling {
        final Entity entity; final ServerWorld world; final Volley g; int age = 0; double lastVy = 0; boolean landed = false;
        Falling(Entity e, ServerWorld w, Volley g) { entity = e; world = w; this.g = g; }
    }
    private static final List<Falling> FALLING = new ArrayList<>();

    /** A mob that was just killed on landing: held still while it dies so blasts cannot carry the body away. */
    private static final class Dying {
        final Entity entity; final ServerWorld world; double lastVy = 0; int ticks = 19; // vanilla removes a body after 20 ticks; we do it a tick early, ourselves
        Dying(Entity e, ServerWorld w) { entity = e; world = w; }
    }
    private static final List<Dying> DYING = new ArrayList<>();

    /** Mobs spawned by the rods carry this tag; their deaths drop no items or XP. */
    private static final String TAG = "orbitalairstrike";
    private static final class Cleanup {
        final ServerWorld world; int ticks = 2;
        final Map<Long, double[]> chunks = new HashMap<>(); // chunk key -> {minY, maxY} of deaths in it
        Cleanup(ServerWorld w) { world = w; }
    }
    private static final List<Cleanup> CLEANUPS = new ArrayList<>();
    private static final Map<ServerWorld, Cleanup> NEW_CLEANUPS = new HashMap<>(); // this tick's batch per world

    @Override
    public void onInitialize() {
        // Click 1 casts the bobber (vanilla). Click 2 reels it in and fires the strike where you are looking.
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClient() || !(player instanceof ServerPlayerEntity sp)) return ActionResult.PASS;
            ItemStack stack = player.getStackInHand(hand);
            if (!stack.isOf(Items.FISHING_ROD)) return ActionResult.PASS;
            if (player.fishHook == null) return ActionResult.PASS;   // click 1: normal cast, nothing spawns yet
            AirstrikeConfig cfg = AirstrikeConfig.read(stack);
            if (cfg.mob.isEmpty()) return ActionResult.PASS;          // unconfigured rod = normal rod
            HitResult hit = player.raycast(AIM_RANGE, 1.0f, false);   // click 2: aim point
            if (hit.getType() != HitResult.Type.BLOCK) {
                sp.sendMessage(Text.literal("Look at a block within " + (int) AIM_RANGE + " blocks to fire"), true);
                return ActionResult.FAIL;                              // keep the bobber out until you aim at something
            }
            LAUNCHES.add(new Launch(cfg, (ServerWorld) world, hit.getPos(), sp));
            CONSUME.add(new Consume(sp, hand));                        // one use: the rod disappears after this reel-in
            return ActionResult.PASS;                                  // vanilla reel-in: bobber goes away, rod wears
        });

        // One tick handler for everything, each step exits immediately when it has nothing to do.
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            tickLaunches();
            tickConsume();
            tickFalling();
            tickCleanup();
        });

        // When a tagged mob dies, wipe the items and XP it just dropped.
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity.getCommandTags().contains(TAG) && entity.getEntityWorld() instanceof ServerWorld sw) {
                Box b = entity.getBoundingBox().expand(1.5);
                Cleanup c = NEW_CLEANUPS.computeIfAbsent(sw, w -> { Cleanup n = new Cleanup(w); CLEANUPS.add(n); return n; });
                for (int cx = (int) Math.floor(b.minX) >> 4; cx <= (int) Math.floor(b.maxX) >> 4; cx++) {
                    for (int cz = (int) Math.floor(b.minZ) >> 4; cz <= (int) Math.floor(b.maxZ) >> 4; cz++) {
                        c.chunks.merge(((long) cx << 32) | (cz & 0xffffffffL), new double[]{b.minY, b.maxY},
                                (o, n) -> { o[0] = Math.min(o[0], n[0]); o[1] = Math.max(o[1], n[1]); return o; });
                    }
                }
            }
        });
        // Drop references to worlds/players/entities when the server stops (matters for singleplayer world switching).
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            LAUNCHES.clear(); FALLING.clear(); DYING.clear(); CLEANUPS.clear(); NEW_CLEANUPS.clear(); CONSUME.clear();
        });

        CommandRegistrationCallback.EVENT.register((d, access, env) -> register(d));
        LOG.info("Orbital Airstrike loaded");
    }

    /** Spawns the mobs of every active volley. */
    private static void tickLaunches() {
        if (LAUNCHES.isEmpty()) return;
        Iterator<Launch> li = LAUNCHES.iterator();
        while (li.hasNext()) {
            Launch l = li.next();
            if (l.type == null) { li.remove(); continue; }   // unknown mob id
            if (l.schedule != null) {                         // scatter mode: random moments, like a real airstrike
                if (l.tick < l.schedule.length) l.pending += l.schedule[l.tick++];
                int n = Math.min(l.pending, MAX_SPAWNS_PER_TICK);
                for (int k = 0; k < n; k++) { spawn(l); l.pending--; l.left--; }
                if (l.left <= 0 || (l.tick >= l.schedule.length && l.pending <= 0)) li.remove();
                continue;
            }
            if (l.cfg.interval <= 0) {
                int n = l.left;                                  // all at once: the whole volley spawns on the same tick so it lands (and blows up) together
                for (int k = 0; k < n; k++) { spawn(l); l.left--; }
            } else if (l.cooldown-- <= 0) {
                spawn(l); l.left--; l.cooldown = l.cfg.interval - 1;
            }
            if (l.left <= 0) li.remove();
        }
    }

    /** After vanilla has reeled the bobber in, delete the fired rod (also covers creative mode, where rods never wear out). */
    private static void tickConsume() {
        if (CONSUME.isEmpty()) return;
        for (Consume c : CONSUME) {
            ItemStack held = c.player.getStackInHand(c.hand);
            if (held.isOf(Items.FISHING_ROD) && !AirstrikeConfig.read(held).mob.isEmpty()) {
                c.player.setStackInHand(c.hand, ItemStack.EMPTY);
            }
        }
        CONSUME.clear();
    }

    /** Falling mobs drop straight down and die only on real ground (or water/lava); dying bodies stay on their spot (they can still be launched straight up). */
    private static void tickFalling() {
        if (FALLING.isEmpty() && DYING.isEmpty()) return;
        // All-at-once volleys: count ticks since the first landing; release when everyone is down (or on timeout).
        java.util.Set<Volley> counting = new java.util.HashSet<>();
        for (Falling f : FALLING) if (f.g != null && f.g.sync && !f.g.released && f.g.wait >= 0) counting.add(f.g);
        for (Volley g : counting) {
            g.wait++;
            if (g.landed >= g.total || g.wait >= SYNC_TIMEOUT_TICKS) g.released = true;
        }
        Iterator<Falling> fi = FALLING.iterator();
        while (fi.hasNext()) {
            Falling f = fi.next();
            Entity e = f.entity;
            if (e.isRemoved()) {                               // gone (void, etc.): it must not keep the rest of the volley waiting
                if (f.g != null) { f.g.total--; if (f.landed) f.g.landed--; }
                fi.remove(); continue;
            }
            f.age++;
            if (f.g != null && f.g.sync && f.g.released && !f.landed) {   // timeout hit: stragglers go off with everyone else, right now
                detonate(f); fi.remove(); continue;
            }
            if (f.landed) {                                   // waiting on the ground for the rest of its volley
                if (f.g.released) { detonate(f); fi.remove(); }
                continue;
            }
            if (f.age >= 2 && (e.isOnGround() || e.isTouchingWater() || e.isInLava())) {
                if (f.g != null && f.g.sync && !f.g.released) {
                    f.landed = true; f.g.landed++;
                    if (f.g.wait < 0) f.g.wait = 0;           // first one down starts the clock
                    if (f.g.landed >= f.g.total) f.g.released = true;   // last one down: go off this very tick
                    f.lastVy = 0;                              // forget the fall speed, or settle() reads the stop as an upward blast and bounces it
                    e.setVelocity(0.0, 0.0, 0.0);              // sit still on the ground
                    continue;
                }
                detonate(f);
                fi.remove();
            } else if (f.age > 600) {
                e.setInvulnerable(false);        // never landed (flyers etc.): back to normal
                if (e instanceof TntEntity tnt) tnt.setFuse(80);
                fi.remove();                     // stop tracking
            }
        }
        // A volley released this tick: everyone who already landed goes off now, not next tick.
        Iterator<Falling> post = FALLING.iterator();
        while (post.hasNext()) {
            Falling f = post.next();
            if (f.g != null && f.g.sync && f.g.released && f.landed && !f.entity.isRemoved()) { detonate(f); post.remove(); }
        }
        // Bodies are removed by us (not by vanilla mid-tick), so any wind burst they release happens right here,
        // and everything is held still straight afterwards: no push is ever applied to anything.
        Iterator<Dying> di = DYING.iterator();
        while (di.hasNext()) {
            Dying d = di.next();
            if (d.entity.isRemoved()) { di.remove(); continue; }
            if (--d.ticks <= 0) {
                d.entity.remove(Entity.RemovalReason.KILLED);           // same removal vanilla does: wind-charged bursts here
                di.remove();
            }
        }
        // Sideways motion is removed; fresh upward pushes (wind bursts) are amplified so things fly higher.
        for (Falling f : FALLING) f.lastVy = settle(f.entity, f.lastVy);
        for (Dying d : DYING) d.lastVy = settle(d.entity, d.lastVy);
    }

    /** What landing does: TNT is lit with a 1-tick fuse where it sits; everything else dies where it landed. */
    private static void detonate(Falling f) {
        Entity e = f.entity;
        if (e instanceof TntEntity tnt) { tnt.setFuse(1); return; }   // TNT is not killed (that would delete it): it explodes where it landed
        e.kill(f.world);                 // dies where it landed
        DYING.add(new Dying(e, f.world));
    }

    /** How much stronger upward pushes are. 1.0 = vanilla; height grows with the square (2.0 is roughly 4x as high). */
    private static final double LAUNCH_BOOST = 2.0;

    /** Zeroes sideways speed and multiplies a fresh upward push by LAUNCH_BOOST. Returns the vertical speed now. */
    private static double settle(Entity e, double lastVy) {
        Vec3d v = e.getVelocity();
        double vy = v.y;
        if (vy > lastVy + 0.2) vy = Math.min(lastVy + (vy - lastVy) * LAUNCH_BOOST, 3.9); // 3.9 = most a client can be told
        if (v.x != 0.0 || v.z != 0.0 || vy != v.y) {
            e.setVelocity(0.0, vy, 0.0);
        }
        return vy;
    }

    /** Wipes the items and XP that dead strike mobs dropped, for two ticks after each death batch. */
    private static void tickCleanup() {
        NEW_CLEANUPS.clear(); // deaths after this point start a new batch
        if (CLEANUPS.isEmpty()) return;
        Iterator<Cleanup> ci = CLEANUPS.iterator();
        while (ci.hasNext()) {
            Cleanup c = ci.next();
            for (Map.Entry<Long, double[]> en : c.chunks.entrySet()) {
                int cx = (int) (en.getKey() >> 32), cz = en.getKey().intValue();
                Box box = new Box(cx * 16 - 1.5, en.getValue()[0], cz * 16 - 1.5, cx * 16 + 17.5, en.getValue()[1], cz * 16 + 17.5);
                for (ItemEntity i : c.world.getEntitiesByClass(ItemEntity.class, box, i -> i.getItemAge() <= 3)) i.discard();
                for (ExperienceOrbEntity o : c.world.getEntitiesByClass(ExperienceOrbEntity.class, box, o -> true)) o.discard();
            }
            if (--c.ticks <= 0) ci.remove();
        }
    }

    private static void spawn(Launch l) {
        AirstrikeConfig cfg = l.cfg; ServerWorld world = l.world; Vec3d pos = l.pos;
        Entity e = l.type.create(world, SpawnReason.COMMAND);
        if (e == null) { l.owner.sendMessage(Text.literal("§cCannot spawn " + cfg.mob), true); l.left = 0; return; }
        int idx = Math.max(0, Math.min(cfg.count - 1, cfg.count - l.left)); // spawn() always runs before left is decremented
        double ox = l.ringX[idx], oz = l.ringZ[idx];
        double sy = Math.min(pos.y + cfg.height, l.topY);
        e.refreshPositionAndAngles(pos.x + ox, sy, pos.z + oz, world.random.nextFloat() * 360f, 0f);
        if (cfg.height > 0) {
            e.setVelocity(0.0, -3.0, 0.0); // launch downward so they slam in fast
            e.setInvulnerable(true);       // crowding/other damage cannot kill them mid-air; only landing does (kill ignores this)
            if (e instanceof TntEntity tnt) tnt.setFuse(TNT_FALL_FUSE); // TNT must not blow up mid-air; landing lights it
        }
        if (e instanceof MobEntity m) {
            m.initialize(world, world.getLocalDifficulty(m.getBlockPos()), SpawnReason.COMMAND, null);
        }
        if (e instanceof LivingEntity le) {
            for (StatusEffectInstance t : l.effects) le.addStatusEffect(new StatusEffectInstance(t));
        }
        e.addCommandTag(TAG);
        world.spawnEntity(e);
        if (cfg.height > 0) { FALLING.add(new Falling(e, world, l.volley)); l.volley.total++; } // airstrike drops die on impact
    }

    /** Identifier suggestions that show a short description tooltip next to each entry. */
    private static CompletableFuture<Suggestions> tipIds(Iterable<Identifier> ids, SuggestionsBuilder b, String tip) {
        String rem = b.getRemaining().toLowerCase(Locale.ROOT);
        Message m = Text.literal(tip);
        for (Identifier id : ids) {
            String full = id.toString();
            if (full.startsWith(rem) || id.getPath().startsWith(rem)) b.suggest(full, m);
        }
        return b.buildFuture();
    }

    /** Example number suggestions with a description tooltip. */
    private static CompletableFuture<Suggestions> tipInts(SuggestionsBuilder b, String tip, int... values) {
        Message m = Text.literal(tip);
        for (int v : values) {
            if (String.valueOf(v).startsWith(b.getRemaining())) b.suggest(v, m);
        }
        return b.buildFuture();
    }

    /** Every configured rod is called "Orbital Airstrike Cannon". */
    private static void nameRod(ItemStack rod, Identifier mob) {
        rod.set(DataComponentTypes.CUSTOM_NAME, Text.literal("Orbital Airstrike Cannon").styled(st -> st.withItalic(false)));
    }

    private static ItemStack heldRod(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity p = ctx.getSource().getPlayer();
        if (p == null) { ctx.getSource().sendError(Text.literal("Players only.")); return null; }
        ItemStack s = p.getMainHandStack();
        if (!s.isOf(Items.FISHING_ROD)) { ctx.getSource().sendError(Text.literal("Hold a fishing rod in your main hand.")); return null; }
        return s;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> intSetting(String name, int min, int max) {
        String tip = switch (name) {
            case "count" -> "How many mobs spawn each time you cast (1-1000)";
            case "height" -> "Blocks above the bobber the mobs fall from (0 = at the bobber)";
            case "spread" -> "Strike radius in blocks: every 1 block is a ring, big ring then small ring and so on (0 = one spot)";
            case "scatter" -> "Spawn every mob at a random moment within this many ticks (0 = off, 20 ticks = 1 second)";
            default -> "Ticks between each mob (0 = all at once, 20 ticks = 1 second)";
        };
        int[] samples = switch (name) {
            case "count" -> new int[]{1, 10, 50, 100};
            case "height" -> new int[]{0, 20, 50, 100};
            case "spread" -> new int[]{0, 5, 10, 20};
            case "scatter" -> new int[]{0, 20, 60, 200};
            default -> new int[]{0, 1, 2, 5};
        };
        return CommandManager.literal(name).then(CommandManager.argument("value", IntegerArgumentType.integer(min, max))
            .suggests((c, b) -> tipInts(b, tip, samples)).executes(c -> {
            ItemStack rod = heldRod(c); if (rod == null) return 0;
            int v = IntegerArgumentType.getInteger(c, "value");
            AirstrikeConfig cfg = AirstrikeConfig.read(rod);
            switch (name) {
                case "count" -> cfg.count = v;
                case "height" -> cfg.height = v;
                case "spread" -> cfg.spread = v;
                case "interval" -> cfg.interval = v;
                case "scatter" -> cfg.scatter = v;
            }
            cfg.write(rod);
            c.getSource().sendFeedback(() -> Text.literal("Set " + name + " = " + v), false);
            return 1;
        }));
    }

    /** /orbitalairstrike give <rods> <mobs> <spread> <height> <mob> [effect] [duration] [amplifier]: nearly-broken rods (1 use left), pre-configured. */
    private static int giveRods(CommandContext<ServerCommandSource> c, boolean withEffect, int duration, int amplifier, int scatter) {
        ServerPlayerEntity p = c.getSource().getPlayer();
        if (p == null) { c.getSource().sendError(Text.literal("Players only.")); return 0; }
        int amount = IntegerArgumentType.getInteger(c, "rods_to_give");
        int mobs = IntegerArgumentType.getInteger(c, "mobs_per_cast");
        int spread = IntegerArgumentType.getInteger(c, "spread_blocks");
        int height = IntegerArgumentType.getInteger(c, "drop_height_blocks");
        Identifier mob = IdentifierArgumentType.getIdentifier(c, "mob_type");
        if (!Registries.ENTITY_TYPE.containsId(mob)) { c.getSource().sendError(Text.literal("Unknown entity: " + mob)); return 0; }
        AirstrikeConfig cfg = new AirstrikeConfig();
        cfg.mob = mob.toString();
        cfg.count = mobs;
        cfg.spread = spread;
        cfg.height = height;
        cfg.scatter = scatter;
        String fx = "";
        if (withEffect) {
            Identifier eid = IdentifierArgumentType.getIdentifier(c, "potion_effect");
            if (!Registries.STATUS_EFFECT.containsId(eid)) { c.getSource().sendError(Text.literal("Unknown effect: " + eid)); return 0; }
            cfg.effects.add(new AirstrikeConfig.Effect(eid.toString(), amplifier + 1, duration)); // stored as level = amplifier + 1
            fx = " + " + eid + " (amp " + amplifier + ", " + duration + "s)";
        }
        for (int i = 0; i < amount; i++) {
            ItemStack rod = new ItemStack(Items.FISHING_ROD);
            cfg.write(rod);
            rod.setDamage(rod.getMaxDamage() - 1);
            nameRod(rod, mob);
            p.getInventory().offerOrDrop(rod);
        }
        String msg = "Gave " + amount + " rod(s): " + mobs + "x " + mob + " | spread " + spread + ", height " + height + (scatter > 0 ? ", scatter " + scatter + " ticks" : "") + fx;
        c.getSource().sendFeedback(() -> Text.literal(msg), false);
        return amount;
    }

    private static void register(CommandDispatcher<ServerCommandSource> d) {
        d.register(CommandManager.literal("orbitalairstrike")
            .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
            .then(CommandManager.literal("mob")
                .then(CommandManager.argument("entity", IdentifierArgumentType.identifier())
                    .suggests((c, b) -> tipIds(Registries.ENTITY_TYPE.getIds(), b, "Mob to spawn (any entity, modded ones too)"))
                    .executes(c -> {
                        ItemStack rod = heldRod(c); if (rod == null) return 0;
                        Identifier id = IdentifierArgumentType.getIdentifier(c, "entity");
                        if (!Registries.ENTITY_TYPE.containsId(id)) {
                            c.getSource().sendError(Text.literal("Unknown entity: " + id)); return 0;
                        }
                        AirstrikeConfig cfg = AirstrikeConfig.read(rod);
                        cfg.mob = id.toString();
                        cfg.write(rod);
                        nameRod(rod, id);
                        c.getSource().sendFeedback(() -> Text.literal("Rod will now spawn " + id), false);
                        return 1;
                    })))
            .then(CommandManager.literal("effect")
                .then(CommandManager.literal("add")
                    .then(CommandManager.argument("effect", IdentifierArgumentType.identifier())
                        .suggests((c, b) -> tipIds(Registries.STATUS_EFFECT.getIds(), b, "Potion effect given to every spawned mob"))
                        .then(CommandManager.argument("level", IntegerArgumentType.integer(1, 255))
.suggests((c, b) -> tipInts(b, "Effect level: 1 = level I, 5 = level V", 1, 2, 3, 5))
                            .then(CommandManager.argument("duration", IntegerArgumentType.integer(1, 1000000))
.suggests((c, b) -> tipInts(b, "Effect length in seconds", 10, 30, 60, 300))
                                .executes(c -> {
                                    ItemStack rod = heldRod(c); if (rod == null) return 0;
                                    Identifier id = IdentifierArgumentType.getIdentifier(c, "effect");
                                    if (!Registries.STATUS_EFFECT.containsId(id)) {
                                        c.getSource().sendError(Text.literal("Unknown effect: " + id)); return 0;
                                    }
                                    int lvl = IntegerArgumentType.getInteger(c, "level");
                                    int dur = IntegerArgumentType.getInteger(c, "duration");
                                    AirstrikeConfig cfg = AirstrikeConfig.read(rod);
                                    cfg.effects.add(new AirstrikeConfig.Effect(id.toString(), lvl, dur));
                                    cfg.write(rod);
                                    c.getSource().sendFeedback(() -> Text.literal("Added " + id + " " + lvl + " for " + dur + "s"), false);
                                    return 1;
                                })))))
                .then(CommandManager.literal("clear").executes(c -> {
                    ItemStack rod = heldRod(c); if (rod == null) return 0;
                    AirstrikeConfig cfg = AirstrikeConfig.read(rod);
                    cfg.effects.clear();
                    cfg.write(rod);
                    c.getSource().sendFeedback(() -> Text.literal("Cleared all effects"), false);
                    return 1;
                })))
            .then(CommandManager.literal("give")
                .then(CommandManager.argument("rods_to_give", IntegerArgumentType.integer(1, 36))
.suggests((c, b) -> tipInts(b, "How many rods to give you (1-36)", 1, 2, 5, 10))
                    .then(CommandManager.argument("mobs_per_cast", IntegerArgumentType.integer(1, 1000))
.suggests((c, b) -> tipInts(b, "How many mobs spawn each time you cast (1-1000)", 1, 10, 50, 100))
                        .then(CommandManager.argument("spread_blocks", IntegerArgumentType.integer(0, 100))
.suggests((c, b) -> tipInts(b, "Strike radius in blocks: every 1 block is a ring, big ring then small ring and so on (0 = one spot)", 0, 5, 10, 20))
                            .then(CommandManager.argument("drop_height_blocks", IntegerArgumentType.integer(0, 300))
.suggests((c, b) -> tipInts(b, "Blocks above the bobber the mobs spawn and fall from (0 = at the bobber)", 0, 20, 50, 100))
                                .then(CommandManager.argument("mob_type", IdentifierArgumentType.identifier())
                                    .suggests((c, b) -> tipIds(Registries.ENTITY_TYPE.getIds(), b, "Mob to spawn (any entity, modded ones too)"))
                                    .executes(c -> giveRods(c, false, 30, 0, 0))
                                    .then(CommandManager.literal("scatter")
                                        .then(CommandManager.argument("scatter_ticks", IntegerArgumentType.integer(1, 1200))
.suggests((c, b) -> tipInts(b, "Spawn every mob at a random moment within this many ticks (20 = 1 second)", 20, 60, 200, 600))
                                            .executes(c -> giveRods(c, false, 30, 0, IntegerArgumentType.getInteger(c, "scatter_ticks")))))
                                    .then(CommandManager.argument("potion_effect", IdentifierArgumentType.identifier())
                                        .suggests((c, b) -> tipIds(Registries.STATUS_EFFECT.getIds(), b, "Potion effect given to every spawned mob"))
                                        .executes(c -> giveRods(c, true, 30, 0, 0))
                                        .then(CommandManager.argument("duration_seconds", IntegerArgumentType.integer(1, 1000000))
.suggests((c, b) -> tipInts(b, "Effect length in seconds (default 30)", 10, 30, 60, 300))
                                            .executes(c -> giveRods(c, true, IntegerArgumentType.getInteger(c, "duration_seconds"), 0, 0))
                                            .then(CommandManager.argument("amplifier", IntegerArgumentType.integer(0, 255))
.suggests((c, b) -> tipInts(b, "Effect strength: 0 = level I, 1 = level II, 4 = level V (default 0)", 0, 1, 2, 4))
                                                .executes(c -> giveRods(c, true, IntegerArgumentType.getInteger(c, "duration_seconds"),
                                                        IntegerArgumentType.getInteger(c, "amplifier"), 0))
                                                .then(CommandManager.argument("scatter_ticks", IntegerArgumentType.integer(1, 1200))
.suggests((c, b) -> tipInts(b, "Spawn every mob at a random moment within this many ticks (20 = 1 second)", 20, 60, 200, 600))
                                                    .executes(c -> giveRods(c, true, IntegerArgumentType.getInteger(c, "duration_seconds"),
                                                            IntegerArgumentType.getInteger(c, "amplifier"), IntegerArgumentType.getInteger(c, "scatter_ticks")))))))))))))
            .then(intSetting("count", 1, 1000))
            .then(intSetting("height", 0, 300))
            .then(intSetting("spread", 0, 100))
            .then(intSetting("interval", 0, 200))
            .then(intSetting("scatter", 0, 1200))
            .then(CommandManager.literal("info").executes(c -> {
                ItemStack rod = heldRod(c); if (rod == null) return 0;
                AirstrikeConfig cfg = AirstrikeConfig.read(rod);
                StringBuilder sb = new StringBuilder("Mob: " + (cfg.mob.isEmpty() ? "(none)" : cfg.mob) + "\nCount: " + cfg.count + "  Height: " + cfg.height + "  Spread: " + cfg.spread + "  Interval: " + cfg.interval + " ticks  Scatter: " + cfg.scatter + " ticks\nEffects:");
                if (cfg.effects.isEmpty()) sb.append(" (none)");
                for (AirstrikeConfig.Effect e : cfg.effects) sb.append("\n - ").append(e.id()).append(" lvl ").append(e.level()).append(" for ").append(e.durationSeconds()).append("s");
                String out = sb.toString();
                c.getSource().sendFeedback(() -> Text.literal(out), false);
                return 1;
            })));
    }
}
