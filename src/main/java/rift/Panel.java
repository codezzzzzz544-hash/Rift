package rift;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.GameType;

/** Tabbed control panel. Each button carries its own click action. */
public class Panel extends ChestMenu {
    private enum Tab {
        HOME("Home", Items.NETHER_STAR, false),
        KINGDOMS("Kingdoms", Items.GOLDEN_HELMET, false),
        WARS("Wars", Items.IRON_SWORD, false),
        HELP("Tutorial", Items.BOOK, false),
        MODES("SMP Modes", Items.COMPASS, true),
        UTILS("Utilities", Items.REDSTONE, true),
        ITEMS("Items", Items.CHEST, true),
        PLAYERS("Players", Items.PLAYER_HEAD, true),
        ADMIN("Admin", Items.COMMAND_BLOCK, true);

        final String title;
        final Item icon;
        final boolean adminOnly;

        Tab(String title, Item icon, boolean adminOnly) {
            this.title = title;
            this.icon = icon;
            this.adminOnly = adminOnly;
        }
    }

    // content area: three rows of seven
    private static final int[] GRID = {19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};

    private final SimpleContainer items;
    private final Map<Integer, Runnable> actions = new HashMap<>();
    private Tab tab = Tab.HOME;
    private int playerPage = 0;

    private Panel(int id, Inventory inventory, SimpleContainer items) {
        super(MenuType.GENERIC_9x6, id, inventory, items, 6);
        this.items = items;
    }

    static void open(ServerPlayer player) {
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> {
            Panel panel = new Panel(id, inventory, new SimpleContainer(54));
            panel.draw((ServerPlayer) p);
            return panel;
        }, Component.literal("✦ Rift ✦").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD)));
    }

    private static boolean admin(ServerPlayer p) {
        return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(p.createCommandSourceStack());
    }

    private ItemStack icon(Item item, String name, ChatFormatting color, String... lines) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(color, ChatFormatting.BOLD));
        List<Component> lore = new ArrayList<>();
        for (String line : lines) lore.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
        stack.set(DataComponents.LORE, new ItemLore(lore));
        return stack;
    }

    private void button(int slot, ItemStack stack, Runnable action) {
        items.setItem(slot, stack);
        if (action != null) actions.put(slot, action);
    }

    private void draw(ServerPlayer viewer) {
        items.clearContent();
        actions.clear();
        boolean isAdmin = admin(viewer);
        if (tab.adminOnly && !isAdmin) tab = Tab.HOME;

        for (int slot = 0; slot < 54; slot++) {
            boolean border = slot < 18 || slot >= 45 || slot % 9 == 0 || slot % 9 == 8;
            if (border) items.setItem(slot, icon(slot >= 9 && slot < 18
                ? Items.PURPLE_STAINED_GLASS_PANE : Items.BLACK_STAINED_GLASS_PANE, " ", ChatFormatting.BLACK));
        }
        int slot = 0;
        for (Tab t : Tab.values()) {
            if (t.adminOnly && !isAdmin) continue;
            ItemStack stack = icon(t.icon, t.title, t == tab ? ChatFormatting.YELLOW : ChatFormatting.WHITE,
                t == tab ? "You are here" : "Click to open");
            if (t == tab) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            button(slot++, stack, () -> tab = t);
        }
        button(49, icon(Items.BARRIER, "Close", ChatFormatting.RED), viewer::closeContainer);

        switch (tab) {
            case HOME -> home(viewer);
            case KINGDOMS -> kingdoms(viewer);
            case WARS -> wars(viewer);
            case HELP -> help();
            case MODES -> modes(viewer);
            case UTILS -> utilities(viewer);
            case ITEMS -> gear(viewer);
            case PLAYERS -> players(viewer);
            case ADMIN -> adminPage(viewer);
        }
    }

    private void home(ServerPlayer viewer) {
        String side = Rift.get("side." + viewer.getUUID());
        String team = Wars.team(viewer);
        button(22, icon(Items.NETHER_STAR, viewer.getScoreboardName(), ChatFormatting.AQUA,
            "Hearts: " + Rift.hearts(viewer), "Strength: " + Rift.strength(viewer),
            "Side you lead: " + (side == null ? "none" : side), "War team: " + (team == null ? "none" : team)), null);
        button(30, icon(Items.GOLDEN_HELMET, "Choose a side", ChatFormatting.GOLD, "Lead the Nether or the Null"),
            () -> tab = Tab.KINGDOMS);
        button(32, icon(Items.BOOK, "How to start a war", ChatFormatting.GREEN, "Open the tutorial"),
            () -> tab = Tab.HELP);
    }

    private void kingdoms(ServerPlayer viewer) {
        button(20, icon(Items.NETHER_BRICKS, "Nether Kingdom", ChatFormatting.RED,
            "Click to lead the Nether", "First time builds the kingdom", "Overwrites the area!"),
            () -> { Kingdom.choose(viewer, "nether"); viewer.closeContainer(); });
        button(24, icon(Items.CRYING_OBSIDIAN, "Null Capital", ChatFormatting.LIGHT_PURPLE,
            "Click to lead the Null", "First time builds the capital", "Overwrites the area!"),
            () -> { Kingdom.choose(viewer, "null"); viewer.closeContainer(); });
        String side = Rift.get("side." + viewer.getUUID());
        if (side == null) return;
        button(38, icon(Items.ENDER_PEARL, "Recall to capital", ChatFormatting.AQUA, "Not during a fight"),
            () -> { Kingdom.recall(viewer, side); viewer.closeContainer(); });
        button(42, icon(Items.GOAT_HORN, "War horn", ChatFormatting.GOLD, "Bring your team to you", "Once a minute"),
            () -> Kingdom.rally(viewer, side));
    }

    private void wars(ServerPlayer viewer) {
        String[] teams = {"red", "blue", "nether", "null"};
        Item[] wool = {Items.RED_WOOL, Items.BLUE_WOOL, Items.NETHER_BRICKS, Items.OBSIDIAN};
        for (int i = 0; i < teams.length; i++) {
            String name = teams[i];
            button(19 + i * 2, icon(wool[i], "Join " + name, ChatFormatting.WHITE, "Become part of this team"),
                () -> Wars.join(viewer, name));
            button(28 + i * 2, icon(Items.IRON_SWORD, "Declare war on " + name, ChatFormatting.RED,
                "Needs someone online on " + name), () -> Wars.declare(viewer, name));
        }
        button(39, icon(Items.LIME_BANNER, "Accept war", ChatFormatting.GREEN), () -> Wars.accept(viewer));
        button(41, icon(Items.WHITE_BANNER, "Surrender", ChatFormatting.YELLOW), () -> Wars.surrender(viewer));
    }

    private void help() {
        String[][] steps = {
            {"1. Pick a team", "Open Wars and join a team"},
            {"2. Recruit", "Friends join your team,", "enemies join another"},
            {"3. Declare", "Click a sword to challenge"},
            {"4. Accept", "The other team clicks", "the green banner"},
            {"5. Fight", "Surrender with the", "white banner"},
        };
        for (int i = 0; i < steps.length; i++) {
            String[] lines = java.util.Arrays.copyOfRange(steps[i], 1, steps[i].length);
            button(20 + i, icon(Items.PAPER, steps[i][0], ChatFormatting.GREEN, lines), null);
        }
    }

    private void toggle(int slot, String key, Item item, String name, String info, ServerPlayer viewer) {
        boolean on = Rift.on(key);
        ItemStack stack = icon(item, name, on ? ChatFormatting.GREEN : ChatFormatting.RED,
            info, on ? "ON - click to turn off" : "OFF - click to turn on");
        if (on) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        button(slot, stack, () -> {
            Rift.toggle(key);
            var everyone = viewer.level().getServer().getPlayerList().getPlayers();
            if (key.equals("level") && !Rift.on("level")) everyone.forEach(p -> Rift.setHearts(p, 10));
            everyone.forEach(Rift::applyStrength);
        });
    }

    private void modes(ServerPlayer v) {
        toggle(20, "lifesteal", Items.APPLE, "Lifesteal SMP", "Kills steal a heart", v);
        toggle(21, "strength", Items.IRON_AXE, "Strength SMP", "Kills give strength", v);
        toggle(22, "unstable", Items.TNT, "Unstable SMP", "One death and you're out", v);
        toggle(23, "level", Items.EXPERIENCE_BOTTLE, "Level SMP", "XP levels set your hearts", v);
        toggle(24, "gems", Items.EMERALD, "Gem SMP", "Held gems give powers", v);
    }

    private void utilities(ServerPlayer v) {
        toggle(20, "rods", Items.FISHING_ROD, "Special rods", "Needed for all rods", v);
        toggle(21, "homes", Items.OAK_DOOR, "Homes", "/sethome and /home", v);
        toggle(22, "veinminer", Items.IRON_PICKAXE, "Vein miner", "Sneak and mine an ore", v);
        toggle(23, "treefeller", Items.OAK_LOG, "Tree feller", "Sneak and chop a log", v);
        toggle(24, "nopvp", Items.SHIELD, "PvP disabled", "Teams at war still fight", v);
        toggle(31, "nofall", Items.FEATHER, "No fall damage", "Fall safely", v);
    }

    private void gift(int slot, ServerPlayer viewer, Item item, String type, String name, String info) {
        button(slot, icon(item, name, ChatFormatting.AQUA, info, "Click to get one"),
            () -> viewer.getInventory().add(Rift.special(item == Items.TNT || item == Items.END_CRYSTAL
                || item == Items.LIGHTNING_ROD || item == Items.FEATHER ? Items.FISHING_ROD : item, type, name)));
    }

    private void gear(ServerPlayer v) {
        gift(20, v, Items.TNT, "nuke", "Nuke Rod", "Rings of TNT");
        gift(21, v, Items.END_CRYSTAL, "stab", "Stab Rod", "Drills downwards");
        gift(22, v, Items.LIGHTNING_ROD, "lightning", "Lightning Rod", "Calls a storm circle");
        gift(23, v, Items.FEATHER, "launch", "Launch Rod", "Flings you forward");
        gift(29, v, Items.EMERALD, "gem_speed", "Speed Gem", "Hold for speed");
        gift(30, v, Items.BLAZE_POWDER, "gem_fire", "Fire Gem", "Hold for fire resistance");
        gift(31, v, Items.AMETHYST_SHARD, "gem_guard", "Guard Gem", "Hold for resistance");
    }

    private void players(ServerPlayer viewer) {
        List<ServerPlayer> all = viewer.level().getServer().getPlayerList().getPlayers();
        int pages = Math.max(1, (all.size() + GRID.length - 1) / GRID.length);
        playerPage = Math.min(playerPage, pages - 1);
        for (int i = 0; i < GRID.length && playerPage * GRID.length + i < all.size(); i++) {
            ServerPlayer p = all.get(playerPage * GRID.length + i);
            boolean out = p.getTags().contains(Rift.OUT);
            button(GRID[i], icon(Items.PLAYER_HEAD, p.getScoreboardName(), out ? ChatFormatting.RED : ChatFormatting.GREEN,
                out ? "OUT - click to revive" : "Hearts: " + Rift.hearts(p) + ", strength: " + Rift.strength(p)),
                () -> revive(viewer, p));
        }
        if (playerPage > 0) button(48, icon(Items.ARROW, "Previous page", ChatFormatting.WHITE), () -> playerPage--);
        if (playerPage < pages - 1) button(50, icon(Items.ARROW, "Next page", ChatFormatting.WHITE), () -> playerPage++);
    }

    private void adminPage(ServerPlayer viewer) {
        var everyone = viewer.level().getServer().getPlayerList().getPlayers();
        button(20, icon(Items.GOLDEN_APPLE, "Heal everyone", ChatFormatting.GOLD, "Health and food"), () ->
            everyone.forEach(p -> {
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
            }));
        button(22, icon(Items.ENDER_EYE, "Bring everyone", ChatFormatting.AQUA, "Teleport all players to you"), () ->
            List.copyOf(everyone).forEach(p -> {
                if (p != viewer) p.teleportTo(viewer.level(), viewer.getX(), viewer.getY(), viewer.getZ(),
                    Set.of(), p.getYRot(), p.getXRot(), true);
            }));
        button(24, icon(Items.LAVA_BUCKET, "Reset stats", ChatFormatting.RED, "Hearts and strength"), () ->
            everyone.forEach(p -> {
                Rift.setHearts(p, 10);
                Rift.setStrength(p, 0);
                Rift.applyStrength(p);
            }));
    }

    private static void revive(ServerPlayer viewer, ServerPlayer target) {
        if (!target.getTags().contains(Rift.OUT) || target.isDeadOrDying()) return;
        target.removeTag(Rift.OUT);
        Rift.setHearts(target, Math.max(3, Rift.hearts(target)));
        target.teleportTo(viewer.level(), viewer.getX(), viewer.getY(), viewer.getZ(),
            Set.of(), target.getYRot(), target.getXRot(), true);
        target.setGameMode(GameType.SURVIVAL);
    }

    @Override
    public void clicked(int slot, int button, ClickType type, Player player) {
        if (!(player instanceof ServerPlayer viewer)) return;
        Runnable action = type == ClickType.PICKUP ? actions.get(slot) : null;
        if (action != null) {
            action.run();
            if (viewer.containerMenu != this) return;
            draw(viewer);
        }
        sendAllDataToRemote();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
