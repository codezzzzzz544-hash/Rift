package rift;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class Rift implements ModInitializer {
    static final String OUT = "rift_out";
    static final int MAX_STRENGTH = 3;
    private static final Properties SETTINGS = new Properties();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("rift.properties");

    static String get(String key) {
        return SETTINGS.getProperty(key);
    }

    static void set(String key, String value) {
        SETTINGS.setProperty(key, value);
        save();
    }

    static boolean on(String mode) {
        return Boolean.parseBoolean(SETTINGS.getProperty(mode, "false"));
    }

    static void toggle(String mode) {
        set(mode, String.valueOf(!on(mode)));
        if (mode.equals("level") && on("level")) set("lifesteal", "false");
        if (mode.equals("lifesteal") && on("lifesteal")) set("level", "false");
    }

    private static void save() {
        try (Writer w = Files.newBufferedWriter(FILE)) {
            SETTINGS.store(w, "Rift modes");
        } catch (IOException e) {
            System.err.println("Rift could not save settings: " + e.getMessage());
        }
    }

    @Override
    public void onInitialize() {
        if (Files.exists(FILE)) {
            try (Reader r = Files.newBufferedReader(FILE)) {
                SETTINGS.load(r);
            } catch (IOException e) {
                System.err.println("Rift could not load settings: " + e.getMessage());
            }
        }

        Tools.register();
        Wars.register();
        Kingdom.register();

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof ServerPlayer victim)) return;
            ServerPlayer killer = source.getEntity() instanceof ServerPlayer k && k != victim ? k : null;
            if (on("lifesteal") && killer != null) {
                if (hearts(victim) <= 1) victim.addTag(OUT);
                setHearts(victim, hearts(victim) - 1);
                setHearts(killer, hearts(killer) + 1);
            }
            if (on("strength")) {
                setStrength(victim, strength(victim) - 1);
                if (killer != null) {
                    setStrength(killer, strength(killer) + 1);
                    applyStrength(killer);
                }
            }
            if (on("unstable")) victim.addTag(OUT);
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            setHearts(newPlayer, hearts(oldPlayer));
            setStrength(newPlayer, strength(oldPlayer));
            applyStrength(newPlayer);
            if (oldPlayer.getTags().contains(OUT)) {
                newPlayer.addTag(OUT);
                newPlayer.setGameMode(GameType.SPECTATOR);
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> applyStrength(handler.getPlayer()));

        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack stack = player.getItemInHand(hand);
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            String type = data == null ? "" : data.copyTag().getStringOr("rift", "");
            if (type.isEmpty() || type.startsWith("gem_") || !on("rods")) return InteractionResult.PASS;
            if (!(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
            if (type.equals("launch")) {
                sp.setDeltaMovement(sp.getLookAngle().scale(2.5));
                sp.hurtMarked = true;
                sp.getCooldowns().addCooldown(stack, 40);
                return InteractionResult.SUCCESS;
            }
            HitResult hit = sp.pick(120, 1.0F, false);
            if (!(hit instanceof BlockHitResult block) || hit.getType() == HitResult.Type.MISS) {
                sp.sendSystemMessage(Component.literal("No target in range."));
                return InteractionResult.SUCCESS;
            }
            stack.shrink(1);
            strike(sp.level(), Vec3.atCenterOf(block.getBlockPos()).add(0, 1, 0), type);
            return InteractionResult.SUCCESS;
        });
    }

    static int hearts(ServerPlayer p) {
        return (int) (p.getAttribute(Attributes.MAX_HEALTH).getBaseValue() / 2);
    }

    static void setHearts(ServerPlayer p, int hearts) {
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(Math.max(1, Math.min(20, hearts)) * 2);
    }

    static int strength(ServerPlayer p) {
        for (int i = 1; i <= MAX_STRENGTH; i++) if (p.getTags().contains("rift_str" + i)) return i;
        return 0;
    }

    static void setStrength(ServerPlayer p, int level) {
        for (int i = 1; i <= MAX_STRENGTH; i++) p.removeTag("rift_str" + i);
        if (level > 0) p.addTag("rift_str" + Math.min(level, MAX_STRENGTH));
    }

    static void applyStrength(ServerPlayer p) {
        p.removeEffect(MobEffects.STRENGTH);
        int level = strength(p);
        if (on("strength") && level > 0) {
            p.addEffect(new MobEffectInstance(MobEffects.STRENGTH, MobEffectInstance.INFINITE_DURATION, level - 1));
        }
    }

    static ItemStack special(Item item, String type, String name) {
        ItemStack stack = new ItemStack(item);
        CompoundTag tag = new CompoundTag();
        tag.putString("rift", type);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static void strike(ServerLevel level, Vec3 c, String type) {
        if (type.equals("lightning")) {
            for (int i = 0; i < 8; i++) {
                LightningBolt bolt = new LightningBolt(EntityType.LIGHTNING_BOLT, level);
                double a = 2 * Math.PI * i / 8;
                bolt.setPos(c.x + Math.cos(a) * 3, c.y, c.z + Math.sin(a) * 3);
                level.addFreshEntity(bolt);
            }
        } else if (type.equals("nuke")) {
            for (int ring = 0; ring <= 6; ring++) {
                int count = Math.max(1, ring * 8);
                for (int i = 0; i < count; i++) {
                    double a = 2 * Math.PI * i / count;
                    tnt(level, c.add(Math.cos(a) * ring * 4, 30, Math.sin(a) * ring * 4), 60);
                }
            }
        } else {
            for (int d = 0; d < 60 && c.y - d > level.getMinY(); d += 2) tnt(level, c.add(0, -d, 0), 10 + d / 4);
        }
    }

    private static void tnt(ServerLevel level, Vec3 at, int fuse) {
        PrimedTnt tnt = new PrimedTnt(level, at.x, at.y, at.z, null);
        tnt.setFuse(fuse);
        level.addFreshEntity(tnt);
    }
}
