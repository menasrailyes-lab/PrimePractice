
package com.primepractice;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;

public class PrimePractice extends JavaPlugin implements Listener, CommandExecutor {

    private final Map<UUID, PlayerData> data = new HashMap<>();
    private final Map<UUID, QueueType> playerQueues = new HashMap<>();
    private final Map<UUID, Match> matches = new HashMap<>();

    private final Set<UUID> rankedQueue = new LinkedHashSet<>();
    private final Set<UUID> unrankedQueue = new LinkedHashSet<>();

    private final Map<UUID, ItemStack[]> kits = new HashMap<>();

    private final String LOBBY_GUI = ChatColor.DARK_GRAY + "PrimePractice";
    private final String KIT_GUI = ChatColor.DARK_GRAY + "Kit Editor";
    private final String PROFILE_GUI = ChatColor.DARK_GRAY + "Your Profile";

    private final String[] TIERS = {
            "LT5", "HT5", "LT4", "HT4", "LT3",
            "HT3", "LT2", "HT2", "LT1", "HT1"
    };

    private final int[] THRESHOLDS = {
            12, 14, 16, 18, 20, 25, 30, 40, 50, 60
    };

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadData();

        getServer().getPluginManager().registerEvents(this, this);

        if (getCommand("practice") != null) {
            getCommand("practice").setExecutor(this);
        }

        getLogger().info("PrimePractice enabled!");
    }

    @Override
    public void onDisable() {
        saveData();
    }

    // =========================
    // PLAYER DATA
    // =========================

    private static class PlayerData {
        int wins = 0;
        int losses = 0;
        int streak = 0;
        String tier = "LT5";
    }

    private enum QueueType {
        RANKED, UNRANKED
    }

    private static class Match {
        UUID player1;
        UUID player2;
        QueueType type;
        Set<UUID> ready = new HashSet<>();
        boolean started = false;
        boolean finished = false;

        Match(UUID p1, UUID p2, QueueType type) {
            this.player1 = p1;
            this.player2 = p2;
            this.type = type;
        }
    }

    private PlayerData getData(Player player) {
        return data.computeIfAbsent(player.getUniqueId(), id -> new PlayerData());
    }

    // =========================
    // SAVE AND LOAD
    // =========================

    private void loadData() {
        ConfigurationSection section = getConfig().getConfigurationSection("players");

        if (section == null) return;

        for (String key : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                PlayerData d = new PlayerData();

                String path = "players." + key + ".";

                d.wins = getConfig().getInt(path + "wins");
                d.losses = getConfig().getInt(path + "losses");
                d.streak = getConfig().getInt(path + "streak");
                d.tier = getConfig().getString(path + "tier", "LT5");

                data.put(uuid, d);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void saveData() {
        for (Map.Entry<UUID, PlayerData> entry : data.entrySet()) {
            String path = "players." + entry.getKey() + ".";
            PlayerData d = entry.getValue();

            getConfig().set(path + "wins", d.wins);
            getConfig().set(path + "losses", d.losses);
            getConfig().set(path + "streak", d.streak);
            getConfig().set(path + "tier", d.tier);
        }

        saveConfig();
    }

    // =========================
    // TIER SYSTEM
    // =========================

    private int tierIndex(String tier) {
        for (int i = 0; i < TIERS.length; i++) {
            if (TIERS[i].equalsIgnoreCase(tier)) return i;
        }
        return 0;
    }

    private String tierForWins(int wins) {
        String result = "LT5";

        for (int i = 0; i < TIERS.length; i++) {
            if (wins >= THRESHOLDS[i]) {
                result = TIERS[i];
            }
        }

        return result;
    }

    private void addWin(Player player, QueueType type) {
        PlayerData d = getData(player);

        if (type == QueueType.RANKED) {
            d.wins++;
            d.streak++;

            String newTier = tierForWins(d.wins);

            if (tierIndex(newTier) > tierIndex(d.tier)) {
                d.tier = newTier;
                player.sendMessage(ChatColor.GREEN + "You ranked up to " + d.tier + "!");
            }
        }

        player.sendMessage(ChatColor.GREEN + "You won the match!");
        saveData();
    }

    private void addLoss(Player player, QueueType type) {
        PlayerData d = getData(player);

        if (type == QueueType.RANKED) {
            d.losses++;
            d.wins = Math.max(0, d.wins - 5);
            d.streak = 0;

            int current = tierIndex(d.tier);

            // Demote only one tier per loss.
            if (current > 0 && d.wins <= THRESHOLDS[current - 1]) {
                d.tier = TIERS[current - 1];
                player.sendMessage(ChatColor.RED + "You were demoted to " + d.tier + "!");
            }
        }

        player.sendMessage(ChatColor.RED + "You lost the match!");
        saveData();
    }

    // =========================
    // LOBBY ITEMS
    // =========================

    private ItemStack createItem(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        if (meta != null) {
            meta.setDisplayName(ChatColor.translateAlternateColorCodes('&', name));
            item.setItemMeta(meta);
        }

        return item;
    }

    private void giveLobbyItems(Player player) {
        player.getInventory().clear();

        player.getInventory().setItem(0,
                createItem(Material.DIAMOND_SWORD, "&aRanked"));

        player.getInventory().setItem(1,
                createItem(Material.IRON_SWORD, "&eUnranked"));

        player.getInventory().setItem(4,
                createItem(Material.CHEST, "&bKit Editor"));

        player.getInventory().setItem(8,
                createItem(Material.PLAYER_HEAD, "&dProfile"));
    }

    private void teleportLobby(Player player) {
        if (getConfig().contains("arena.lobby")) {
            Location location = getConfig().getLocation("arena.lobby");

            if (location != null) {
                player.teleport(location);
            }
        }

        player.setHealth(20);
        player.setFoodLevel(20);
        player.setFireTicks(0);
        player.getInventory().clear();
        giveLobbyItems(player);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        getData(player);
        teleportLobby(player);
    }

    // =========================
    // MAIN GUI
    // =========================

    private void openMainGUI(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, LOBBY_GUI);

        inv.setItem(10, createItem(Material.DIAMOND_SWORD, "&aRanked"));
        inv.setItem(13, createItem(Material.IRON_SWORD, "&eUnranked"));
        inv.setItem(16, createItem(Material.CHEST, "&bKit Editor"));

        player.openInventory(inv);
    }

    private void openProfile(Player player) {
        PlayerData d = getData(player);

        Inventory inv = Bukkit.createInventory(null, 27, PROFILE_GUI);

        ItemStack profile = createItem(
                Material.PLAYER_HEAD,
                "&d" + player.getName()
        );

        ItemMeta meta = profile.getItemMeta();

        if (meta != null) {
            meta.setLore(Arrays.asList(
                    ChatColor.GRAY + "Wins: " + d.wins,
                    ChatColor.GRAY + "Losses: " + d.losses,
                    ChatColor.GRAY + "Win Streak: " + d.streak,
                    ChatColor.GRAY + "Tier: " + d.tier
            ));

            profile.setItemMeta(meta);
        }

        inv.setItem(13, profile);
        player.openInventory(inv);
    }

    // =========================
    // KIT EDITOR
    // =========================

    private void openKitEditor(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, KIT_GUI);

        ItemStack[] saved = kits.get(player.getUniqueId());

        if (saved != null) {
            for (int i = 0; i < Math.min(36, saved.length); i++) {
                if (saved[i] != null) {
                    inv.setItem(i, saved[i].clone());
                }
            }
        } else {
            ItemStack[] current = player.getInventory().getStorageContents();

            for (int i = 0; i < Math.min(36, current.length); i++) {
                if (current[i] != null) {
                    inv.setItem(i, current[i].clone());
                }
            }
        }

        inv.setItem(49, createItem(Material.EMERALD, "&aSave Kit"));

        player.openInventory(inv);
    }

    private void saveKit(Player player, Inventory inv) {
        ItemStack[] contents = new ItemStack[36];

        for (int i = 0; i < 36; i++) {
            ItemStack item = inv.getItem(i);
            contents[i] = item == null ? null : item.clone();
        }

        kits.put(player.getUniqueId(), contents);

        player.sendMessage(ChatColor.GREEN + "Your kit has been saved!");
    }

    private void applyKit(Player player) {
        ItemStack[] saved = kits.get(player.getUniqueId());

        player.getInventory().clear();

        if (saved != null) {
            ItemStack[] copy = new ItemStack[36];

            for (int i = 0; i < 36; i++) {
                copy[i] = saved[i] == null ? null : saved[i].clone();
            }

            player.getInventory().setStorageContents(copy);
        } else {
            player.getInventory().addItem(
                    new ItemStack(Material.IRON_SWORD),
                    new ItemStack(Material.COOKED_BEEF, 16)
            );
        }
    }

    // =========================
    // QUEUE SYSTEM
    // =========================

    private void joinQueue(Player player, QueueType type) {
        leaveQueue(player);

        if (matches.containsKey(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "You are already in a match!");
            return;
        }

        Set<UUID> queue = type == QueueType.RANKED
                ? rankedQueue : unrankedQueue;

        queue.add(player.getUniqueId());
        playerQueues.put(player.getUniqueId(), type);

        player.sendMessage(ChatColor.GREEN + "Searching for a "
                + type.name() + " opponent...");

        matchPlayers(type);
    }

    private void leaveQueue(Player player) {
        UUID id = player.getUniqueId();

        rankedQueue.remove(id);
        unrankedQueue.remove(id);
        playerQueues.remove(id);
    }

    private void matchPlayers(QueueType type) {
        Set<UUID> queue = type == QueueType.RANKED
                ? rankedQueue : unrankedQueue;

        while (queue.size() >= 2) {
            Iterator<UUID> iterator = queue.iterator();

            UUID p1 = iterator.next();
            UUID p2 = iterator.next();

            queue.remove(p1);
            queue.remove(p2);

            playerQueues.remove(p1);
            playerQueues.remove(p2);

            Player player1 = Bukkit.getPlayer(p1);
            Player player2 = Bukkit.getPlayer(p2);

            if (player1 == null || player2 == null) continue;

            if (matches.containsKey(p1) || matches.containsKey(p2)) continue;

            startMatch(player1, player2, type);
        }
    }

    // =========================
    // MATCH SYSTEM
    // =========================

    private void startMatch(Player p1, Player p2, QueueType type) {
        Location spawn1 = getConfig().getLocation("arena.spawn1");
        Location spawn2 = getConfig().getLocation("arena.spawn2");

        if (spawn1 == null || spawn2 == null) {
            p1.sendMessage(ChatColor.RED + "Arena spawns are not configured!");
            p2.sendMessage(ChatColor.RED + "Arena spawns are not configured!");
            return;
        }

        Match match = new Match(
                p1.getUniqueId(),
                p2.getUniqueId(),
                type
        );

        matches.put(p1.getUniqueId(), match);
        matches.put(p2.getUniqueId(), match);

        p1.closeInventory();
        p2.closeInventory();

        p1.teleport(spawn1);
        p2.teleport(spawn2);

        preparePlayer(p1);
        preparePlayer(p2);

        p1.sendMessage(ChatColor.YELLOW + "Right-click a fence block when ready!");
        p2.sendMessage(ChatColor.YELLOW + "Right-click a fence block when ready!");
    }

    private void preparePlayer(Player player) {
        player.setHealth(20);
        player.setFoodLevel(20);
        player.setFireTicks(0);
        player.getInventory().clear();

        applyKit(player);
    }

    private void beginCountdown(Match match) {
        if (match.started || match.finished) return;

        match.started = true;

        new BukkitRunnable() {
            int count = 3;

            @Override
            public void run() {
                Player p1 = Bukkit.getPlayer(match.player1);
                Player p2 = Bukkit.getPlayer(match.player2);

                if (p1 == null || p2 == null || match.finished) {
                    cancel();
                    return;
                }

                if (count > 0) {
                    p1.sendTitle(
                            ChatColor.GREEN + "" + count,
                            ChatColor.GRAY + "Get ready!",
                            0, 20, 0
                    );

                    p2.sendTitle(
                            ChatColor.GREEN + "" + count,
                            ChatColor.GRAY + "Get ready!",
                            0, 20, 0
                    );

                    count--;
                } else {
                    p1.sendTitle(ChatColor.GREEN + "FIGHT!", "", 0, 30, 10);
                    p2.sendTitle(ChatColor.GREEN + "FIGHT!", "", 0, 30, 10);
                    cancel();
                }
            }
        }.runTaskTimer(this, 0L, 20L);
    }

    private void finishMatch(Match match, UUID winnerId) {
        if (match.finished) return;

        match.finished = true;

        UUID loserId = match.player1.equals(winnerId)
                ? match.player2 : match.player1;

        Player winner = Bukkit.getPlayer(winnerId);
        Player loser = Bukkit.getPlayer(loserId);

        if (winner != null) {
            addWin(winner, match.type);
        }

        if (loser != null) {
            addLoss(loser, match.type);
        }

        matches.remove(match.player1);
        matches.remove(match.player2);

        if (winner != null) {
            Bukkit.getScheduler().runTaskLater(this,
                    () -> teleportLobby(winner), 40L);
        }

        if (loser != null) {
            Bukkit.getScheduler().runTaskLater(this,
                    () -> teleportLobby(loser), 40L);
        }
    }

    // =========================
    // FENCE READY SYSTEM
    // =========================

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null) return;

        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        Match match = matches.get(id);

        if (match == null) return;

        Material material = event.getClickedBlock().getType();

        if (!material.name().endsWith("_FENCE")) return;

        event.setCancelled(true);

        if (match.started || match.finished) return;

        match.ready.add(id);

        player.sendMessage(ChatColor.GREEN + "You are ready!");

        Player opponent = Bukkit.getPlayer(
                match.player1.equals(id) ? match.player2 : match.player1
        );

        if (opponent != null) {
            opponent.sendMessage(
                    ChatColor.YELLOW + player.getName() + " is ready!"
            );
        }

        if (match.ready.contains(match.player1)
                && match.ready.contains(match.player2)) {
            beginCountdown(match);
        }
    }

    // =========================
    // DEATH AND QUIT
    // =========================

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player loser = event.getEntity();
        Match match = matches.get(loser.getUniqueId());

        if (match == null) return;

        event.getDrops().clear();
        event.setDroppedExp(0);

        Player killer = loser.getKiller();

        if (killer != null
                && matches.get(killer.getUniqueId()) == match) {
            finishMatch(match, killer.getUniqueId());
        } else {
            UUID winnerId = match.player1.equals(loser.getUniqueId())
                    ? match.player2 : match.player1;

            finishMatch(match, winnerId);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();

        if (!matches.containsKey(player.getUniqueId())) {
            Location lobby = getConfig().getLocation("arena.lobby");

            if (lobby != null) {
                event.setRespawnLocation(lobby);
            }
        }

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline()
                    && !matches.containsKey(player.getUniqueId())) {
                giveLobbyItems(player);
            }
        }, 1L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        leaveQueue(player);

        Match match = matches.get(id);

        if (match != null && !match.finished) {
            UUID winnerId = match.player1.equals(id)
                    ? match.player2 : match.player1;

            finishMatch(match, winnerId);
        }

        saveData();
    }

    // =========================
    // INVENTORY EVENTS
    // =========================

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        String title = event.getView().getTitle();

        if (title.equals(LOBBY_GUI)) {
            event.setCancelled(true);

            if (event.getRawSlot() == 10) {
                joinQueue(player, QueueType.RANKED);
                player.closeInventory();
            } else if (event.getRawSlot() == 13) {
                joinQueue(player, QueueType.UNRANKED);
                player.closeInventory();
            } else if (event.getRawSlot() == 16) {
                openKitEditor(player);
            }

            return;
        }

        if (title.equals(PROFILE_GUI)) {
            event.setCancelled(true);
            return;
        }

        if (title.equals(KIT_GUI)) {
            if (event.getRawSlot() >= 54) return;

            if (event.getRawSlot() == 49) {
                event.setCancelled(true);
                saveKit(player, event.getInventory());
                player.closeInventory();
                return;
            }

            if (event.getRawSlot() >= 36) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTitle().equals(LOBBY_GUI)
                || event.getView().getTitle().equals(PROFILE_GUI)) {
            event.setCancelled(true);
        }

        if (event.getView().getTitle().equals(KIT_GUI)) {
            for (int slot : event.getRawSlots()) {
                if (slot >= 36 && slot < 54) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    // =========================
    // HOTBAR INTERACTIONS
    // =========================

    @EventHandler
    public void onHotbarUse(PlayerInteractEvent event) {
        if (event.getItem() == null) return;

        Player player = event.getPlayer();
        String name = event.getItem().getItemMeta() != null
                ? event.getItem().getItemMeta().getDisplayName()
                : "";

        if (name.equals(ChatColor.GREEN + "Ranked")) {
            event.setCancelled(true);
            joinQueue(player, QueueType.RANKED);

        } else if (name.equals(ChatColor.YELLOW + "Unranked")) {
            event.setCancelled(true);
            joinQueue(player, QueueType.UNRANKED);

        } else if (name.equals(ChatColor.AQUA + "Kit Editor")) {
            event.setCancelled(true);
            openKitEditor(player);

        } else if (name.equals(ChatColor.LIGHT_PURPLE + "Profile")) {
            event.setCancelled(true);
            openProfile(player);
        }
    }

    // =========================
    // COMMANDS
    // =========================

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Players only!");
            return true;
        }

        if (args.length == 0) {
            openMainGUI(player);
            return true;
        }

        if (!player.hasPermission("primepractice.admin")) {
            player.sendMessage(ChatColor.RED + "No permission!");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "setspawn1" -> {
                getConfig().set("arena.spawn1", player.getLocation());
                saveConfig();
                player.sendMessage(ChatColor.GREEN + "Spawn 1 saved!");
            }

            case "setspawn2" -> {
                getConfig().set("arena.spawn2", player.getLocation());
                saveConfig();
                player.sendMessage(ChatColor.GREEN + "Spawn 2 saved!");
            }

            case "setlobby" -> {
                getConfig().set("arena.lobby", player.getLocation());
                saveConfig();
                player.sendMessage(ChatColor.GREEN + "Lobby saved!");
            }

            default -> player.sendMessage(
                    ChatColor.YELLOW + "Commands: /practice, "
                            + "/practice setspawn1, setspawn2, setlobby"
            );
        }

        return true;
    }
}
