package org.example.worldreset;

import net.kyori.adventure.text.Component;
import dev.faststats.bukkit.BukkitContext;
import dev.faststats.Metrics;
import org.bukkit.*;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.generator.structure.Structure;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BiomeSearchResult;
import org.bukkit.util.StringUtil;
import org.bukkit.util.StructureSearchResult;
import org.jetbrains.annotations.NotNull;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.net.URL;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public class Main extends JavaPlugin implements Listener {

    private final BukkitContext fastStatsContext = new BukkitContext.Factory(this, "77f1c93e67dcb0f9222df2278006c23b")
            .metrics(Metrics.Factory::create)
            .create();

    private String gameWorldName;
    private final String limboWorldName = "limbo";
    private FileConfiguration langConfig;
    private FileConfiguration recordsConfig;
    private File recordsFile;

    private boolean isResetting = false;
    private boolean isBackupLoading = false;
    private boolean isDelayingReset = false; // true during delay-in countdown before actual reset
    private boolean parallelDelayOutRunning = false; // true when delay-out countdown started parallel with generation
    private boolean isGameReady = false;
    private Difficulty lastSavedDifficulty = Difficulty.NORMAL;

    // --- DAMAGE INDICATOR / ACTION BAR DUAL MODE ---
    private boolean damageIndicatorEnabled = true;
    private int damageIndicatorDuration = 3;
    private String damageIndicatorFormat = "&c{player} -{damage}❤";
    private static volatile String activeActionBarNotification = null;
    private static volatile long actionBarNotificationExpiresAt = 0L;

    public static void setActionBarNotification(String message, long durationMs) {
        if (message == null || message.isEmpty()) return;
        activeActionBarNotification = message;
        actionBarNotificationExpiresAt = System.currentTimeMillis() + durationMs;
    }

    // --- ZMIENNE TIMERA ---
    private boolean timerEnabled;
    private String timerMode;
    private String timerScope;
    private String timerGoalType;
    private String timerGoalValue;

    private boolean timerRunning = false;
    private boolean goalReachedPause = false;
    private long globalStartTime = 0;
    private long globalElapsedTime = 0;
    private int globalElapsedTicks = 0;
    private BukkitTask timerTask;

    private final Map<UUID, Long> playerStartTimes = new HashMap<>();
    private final Map<UUID, Long> playerElapsedTimes = new HashMap<>();
    private final Map<UUID, Integer> playerElapsedTicks = new HashMap<>();
    private final Set<UUID> playersFinished = new HashSet<>();
    private final Set<UUID> playersDeathLocked = new HashSet<>(); // Blokada graczy na ekranie smierci (zabezpieczenie przed limbo)

    // --- ZMIENNE KOMPASU (RADARU) ---
    private boolean compassEnabled;
    private boolean clearScoreboardOnReset;
    private boolean preserveGamerules = true;
    private final Map<String, String> savedGameRules = new HashMap<>();

    // --- ZMIENNE AUTORESETU ---
    private boolean autoResetEnabled;
    private boolean autoResetVisible;
    private boolean autoResetLoop;
    private boolean autoResetPaused;
    private long autoResetTotalSeconds;
    private long autoResetRemainingSeconds;
    private BukkitTask autoResetTask;
    private int deathLimit = 1;
    private int currentRunDeaths = 0;

    // --- ZMIENNE DELAY LIMBO ---
    private int limboDelayIn;  // sekundy opóźnienia wejścia do limbo (automatyczne)
    private int limboDelayOut; // sekundy opóźnienia wyjścia z limbo (automatyczne)
    private boolean limboNewPlayersToLimbo = false;
    private boolean limboStartInLimbo = false;
    private boolean isWaitingStartupInLimbo = false;
    private int tempCustomDelayOut = -1;
    private final Map<UUID, BukkitTask> activeCountdowns = new HashMap<>();
    private final Map<UUID, Map<String, Object>> limboSavedStates = new HashMap<>(); // Player states saved when entering limbo
    private File limboPlayersFile;
    private FileConfiguration limboPlayersConfig;
    private boolean isLimboAllActive = false;
    private final Set<UUID> currentRunParticipants = new HashSet<>();
    private final Set<UUID> boatGivenPlayers = new HashSet<>(); // Track who got a boat for water spawn
    private boolean waterSpawnActive = false; // True if current spawn is on water
    private boolean skipFindSafeSpawn = false; // True if ocean island spawn already found correct location
    private FileConfiguration lastPlayerSnapshot; // Saved before reset, used in backup

    // User preferences (language & silent)
    private final Map<UUID, String> playerLanguages = new HashMap<>();
    private final Map<UUID, Boolean> playerSilent = new HashMap<>();
    private FileConfiguration userDataConfig;
    private File userDataFile;
    private FileConfiguration messagesEnConfig;
    private FileConfiguration messagesDeConfig;
    private FileConfiguration messagesPlConfig;
    private final ThreadLocal<CommandSender> currentSender = new ThreadLocal<>();

    // Structure list (Overworld only)
    private final List<String> STRUCTURE_NAMES = new ArrayList<>();

    // Biome list (Overworld popular)
    private final List<String> BIOME_NAMES = new ArrayList<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();
        loadConfigValues();
        updateResourceFile("messages_en.yml");
        updateResourceFile("messages_de.yml");
        updateResourceFile("messages_pl.yml");
        saveResource("placeholderapi.yml", true);
        saveResource("scoreboard.yml", true);
        loadLanguage();
        loadUserData();
        createTemplateFolders();
        createDatapacksFolder();
        loadRecordsFile();
        initLimboPlayersConfig();
        initDynamicNames();

        if (!limboWorldName.equals(Bukkit.getWorlds().getFirst().getName())) {
            String mainWorldName = Bukkit.getWorlds().getFirst().getName();
            File limboDir = new File(Bukkit.getWorldContainer(), limboWorldName);
            File migratedLimboDir = new File(Bukkit.getWorldContainer(), mainWorldName + "/dimensions/minecraft/" + limboWorldName);
            
            if (!limboDir.exists() && !migratedLimboDir.exists()) {
                copyDirectoryFromJar(limboDir);
                File uidFile = new File(limboDir, "uid.dat");
                if (uidFile.exists()) {
                    uidFile.delete();
                }
            }
            
            try {
                new WorldCreator(limboWorldName).createWorld();
            } catch (Exception e) {
                getLogger().severe("Failed to load limbo world: " + e.getMessage());
                getLogger().info("Attempting to load limbo in safe flat fallback mode...");
                try {
                    if (limboDir.exists()) {
                        deleteDirectoryRecursive(limboDir);
                    }
                    new WorldCreator(limboWorldName).type(WorldType.FLAT).createWorld();
                } catch (Exception ex) {
                    getLogger().severe("Could not generate fallback limbo: " + ex.getMessage());
                }
            }
            configureLimboWorld(Bukkit.getWorld(limboWorldName));
        } else {
            configureLimboWorld(Bukkit.getWorlds().getFirst());
        }

        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("worldreset")).setTabCompleter(this);

        if (Bukkit.getWorld(gameWorldName) == null) {
            loadGameWorlds();
        }
        if (limboStartInLimbo) {
            isGameReady = false;
            isWaitingStartupInLimbo = true;
        } else {
            isGameReady = true;
        }
        applyLocatorBarGamerule();
        Bukkit.getScheduler().runTask(Main.this, () -> injectDatapacksToWorld(gameWorldName));

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new WorldResetExpansion().register();
            getLogger().info("Zarejestrowano integrację z PlaceholderAPI!");
        }

        getLogger().info("WorldReset v" + getPluginMeta().getVersion() + " enabled.");

        if (fastStatsContext != null) {
            fastStatsContext.ready();
        }

        // bStats Metrics
        int bStatsPluginId = 33834;
        new org.bstats.bukkit.Metrics(this, bStatsPluginId);

        // Start autoreset timer if enabled and not paused
        if (autoResetEnabled && !autoResetPaused) {
            autoResetRemainingSeconds = autoResetTotalSeconds;
            startAutoResetTimer();
        }

        // Global Limbo Waiting Task (runs continuously during reset/backup scan)
        new BukkitRunnable() {
            int tickCount = 0;
            @Override
            public void run() {
                if (isResetting && !isGameReady) {
                    tickCount++;
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        if (p.getWorld().getName().equals(limboWorldName)) {
                            // Only show if the player isn't currently seeing an active entrance/exit countdown
                            if (!activeCountdowns.containsKey(p.getUniqueId())) {
                                String waitMsg = isBackupLoading
                                        ? getSubtitle(p, "limbo-backup-loading", "Loading backup...")
                                        : getSubtitle(p, "limbo-waiting", "Scanning world...");
                                if (waitMsg.endsWith("...")) {
                                    waitMsg = waitMsg.substring(0, waitMsg.length() - 3) + ".".repeat(tickCount % 4);
                                }
                                sendTitleToPlayer(p, "§e⏳", "§7" + waitMsg, 0, 30, 10);
                            }
                        }
                    }
                }
            }
        }.runTaskTimer(this, 20L, 10L);

        // Periodic chat reminder when server starts in Limbo waiting mode (every 60 seconds)
        new BukkitRunnable() {
            @Override
            public void run() {
                if (isWaitingStartupInLimbo) {
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        if (p.getWorld().getName().equals(limboWorldName)) {
                            p.sendMessage(getMsg(p, "limbo_waiting_startup_chat"));
                        }
                    }
                }
            }
        }.runTaskTimer(this, 1200L, 1200L);

        // Initialize autoreset scoreboard values (0 if disabled)
        Bukkit.getScheduler().runTaskLater(this, this::syncAutoResetScoreboard, 5L);
    }

    @Override
    public void onDisable() {
        saveUserData();
        saveLimboPlayersFile();
        if (fastStatsContext != null) {
            fastStatsContext.shutdown();
        }
        stopAutoResetTimer();
    }

    private void loadConfigValues() {
        reloadConfig();
        gameWorldName = getConfig().getString("game-world-name", "game_world");
        if (gameWorldName.equalsIgnoreCase("world")) {
            getLogger().warning("You cannot use 'world' as game-world-name! Changing to 'game_world'.");
            gameWorldName = "game_world";
            getConfig().set("game-world-name", "game_world");
            saveConfig();
        }

        timerEnabled = getConfig().getBoolean("timer.enabled", false);
        timerMode = getConfig().getString("timer.mode", "RTA").toUpperCase();
        timerScope = getConfig().getString("timer.scope", "GLOBAL").toUpperCase();
        timerGoalType = getConfig().getString("timer.goal.type", "NONE").toUpperCase();

        timerGoalValue = getConfig().getString("timer.goal.value", "");
        if (timerGoalType.equals("ENTITY") || timerGoalType.equals("ADVANCEMENT")) {
            timerGoalValue = timerGoalValue.toLowerCase();
        } else {
            timerGoalValue = timerGoalValue.toUpperCase();
        }

        compassEnabled = getConfig().getBoolean("compass.enabled", true);
        clearScoreboardOnReset = getConfig().getBoolean("scoreboard.clear-on-reset", false);
        preserveGamerules = getConfig().getBoolean("preserve-gamerules", true);

        // AutoReset
        autoResetEnabled = getConfig().getBoolean("autoreset.enabled", false);
        autoResetVisible = getConfig().getBoolean("autoreset.visible", true);
        autoResetLoop = getConfig().getBoolean("autoreset.loop", true);
        autoResetPaused = getConfig().getBoolean("autoreset.paused", true);
        deathLimit = getConfig().getInt("death-limit", 1);
        autoResetTotalSeconds = parseTimeToSeconds(getConfig().getString("autoreset.time", "1h"));
        if (autoResetRemainingSeconds <= 0) {
            autoResetRemainingSeconds = autoResetTotalSeconds;
        }

        // Limbo delay & features
        limboDelayIn = getConfig().getInt("limbo.delay-in", 0);
        limboDelayOut = getConfig().getInt("limbo.delay-out", 0);
        limboNewPlayersToLimbo = getConfig().getBoolean("limbo.new-players-to-limbo", false);
        limboStartInLimbo = getConfig().getBoolean("limbo.start-in-limbo", false);

        // Damage indicator
        damageIndicatorEnabled = getConfig().getBoolean("damage-indicator.enabled", true);
        damageIndicatorDuration = Math.max(1, getConfig().getInt("damage-indicator.duration", 3));
        damageIndicatorFormat = getConfig().getString("damage-indicator.format", "&c{player} -{damage}❤");
    }

    // --- HELPER METHODS ---

    private File getTemplateFolder() {
        String folderName = getConfig().getString("template.folder", "WorldReset_Templates");
        File templatesFolder = new File(folderName);
        if (!templatesFolder.isAbsolute()) {
            templatesFolder = new File(getDataFolder(), folderName);
        }
        return templatesFolder;
    }

    private File getDatapacksFolder() {
        String folderName = getConfig().getString("datapacks.folder", "WorldReset_Datapacks");
        File datapacksFolder = new File(folderName);
        if (!datapacksFolder.isAbsolute()) {
            datapacksFolder = new File(getDataFolder(), folderName);
        }
        return datapacksFolder;
    }

    private void broadcastKey(String key) {
        broadcastKey(key, Collections.emptyMap());
    }

    private void broadcastKey(String key, String placeholder, String replacement) {
        broadcastKey(key, Collections.singletonMap(placeholder, replacement));
    }

    private void broadcastKey(String key, Map<String, String> replacements) {
        String consoleMsg = getMsg(key);
        for (Map.Entry<String, String> e : replacements.entrySet()) {
            consoleMsg = consoleMsg.replace(e.getKey(), e.getValue());
        }
        Bukkit.getConsoleSender().sendMessage(consoleMsg);

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!isPlayerSilent(p)) {
                String playerMsg = getMsg(p, key);
                for (Map.Entry<String, String> e : replacements.entrySet()) {
                    playerMsg = playerMsg.replace(e.getKey(), e.getValue());
                }
                p.sendMessage(playerMsg);
            }
        }
    }

    private boolean isPlayerSilent(Player p) {
        if (p == null) return false;
        boolean globalSilent = !getConfig().getBoolean("broadcast-messages", true);
        return playerSilent.getOrDefault(p.getUniqueId(), globalSilent);
    }

    private void sendLimboWelcomeMessage(Player p) {
        if (p == null || !p.isOnline() || isPlayerSilent(p)) return;

        boolean canSelf = !hasPerm(p, "worldreset.limbo.self");
        boolean canStart = !hasPerm(p, "worldreset.start");
        boolean canReset = !hasPerm(p, "worldreset.reset");

        if (canSelf && canStart && canReset) {
            p.sendMessage(getMsg(p, "limbo-join-admin"));
        } else if (canSelf && canStart) {
            p.sendMessage(getMsg(p, "limbo-join-start-self"));
        } else if (canStart) {
            p.sendMessage(getMsg(p, "limbo-join-start"));
        } else if (canSelf) {
            p.sendMessage(getMsg(p, "limbo-join"));
        } else {
            p.sendMessage(getMsg(p, "limbo-join-simple"));
        }
    }

    private void configureLimboWorld(World w) {
        if (w != null) {
            w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            w.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            w.setGameRule(GameRule.DO_FIRE_TICK, false);
            w.setTime(6000);
        }
    }

    private void copyDirectoryFromJar(File targetDir) {
        try {
            URL jarUrl = this.getClass().getProtectionDomain().getCodeSource().getLocation();
            try (JarFile jarFile = new JarFile(new File(jarUrl.toURI()))) {
                Enumeration<JarEntry> entries = jarFile.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    String entryName = entry.getName();
                    if (entryName.startsWith("internal_map" + "/")) {
                        String fileName = entryName.substring("internal_map".length() + 1);
                        if (fileName.isEmpty()) continue;
                        File destFile = new File(targetDir, fileName);
                        if (entry.isDirectory()) {
                            if (!destFile.mkdirs()) {}
                        }
                        else {
                            if (!destFile.getParentFile().mkdirs()) {}
                            try (InputStream is = jarFile.getInputStream(entry);
                                 FileOutputStream fos = new FileOutputStream(destFile)) {
                                byte[] buffer = new byte[1024]; int length;
                                while ((length = is.read(buffer)) > 0) fos.write(buffer, 0, length);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) { 
            logErrorToFile("Error extracting limbo map", e); 
            // Abort world loading if critical files couldn't be extracted
            throw new RuntimeException("Failed to extract Limbo structure from JAR file!", e);
        }
    }

    private void loadUserData() {
        userDataFile = new File(getDataFolder(), "userdata.yml");
        if (!userDataFile.exists()) {
            try {
                if (userDataFile.getParentFile() != null) userDataFile.getParentFile().mkdirs();
                userDataFile.createNewFile();
            } catch (Exception e) {
                logErrorToFile("Error creating userdata.yml", e);
            }
        }
        userDataConfig = YamlConfiguration.loadConfiguration(userDataFile);
        if (userDataConfig.isConfigurationSection("players")) {
            for (String key : userDataConfig.getConfigurationSection("players").getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    if (userDataConfig.contains("players." + key + ".language")) {
                        playerLanguages.put(uuid, userDataConfig.getString("players." + key + ".language"));
                    }
                    if (userDataConfig.contains("players." + key + ".silent")) {
                        playerSilent.put(uuid, userDataConfig.getBoolean("players." + key + ".silent"));
                    }
                } catch (IllegalArgumentException ignored) {}
            }
        }
    }

    private void saveUserData() {
        if (userDataConfig == null || userDataFile == null) return;
        for (Map.Entry<UUID, String> entry : playerLanguages.entrySet()) {
            userDataConfig.set("players." + entry.getKey() + ".language", entry.getValue());
        }
        for (Map.Entry<UUID, Boolean> entry : playerSilent.entrySet()) {
            userDataConfig.set("players." + entry.getKey() + ".silent", entry.getValue());
        }
        try {
            userDataConfig.save(userDataFile);
        } catch (Exception e) {
            logErrorToFile("Error saving userdata.yml", e);
        }
    }

    private void loadLanguage() {
        updateResourceFile("messages_en.yml");
        updateResourceFile("messages_de.yml");
        updateResourceFile("messages_pl.yml");

        String lang = getConfig().getString("language", "en");
        File langFile = new File(getDataFolder(), "messages_" + lang + ".yml");
        if (!langFile.exists()) langFile = new File(getDataFolder(), "messages_en.yml");
        langConfig = YamlConfiguration.loadConfiguration(langFile);

        File enFile = new File(getDataFolder(), "messages_en.yml");
        messagesEnConfig = enFile.exists() ? YamlConfiguration.loadConfiguration(enFile) : langConfig;

        File deFile = new File(getDataFolder(), "messages_de.yml");
        messagesDeConfig = deFile.exists() ? YamlConfiguration.loadConfiguration(deFile) : langConfig;

        File plFile = new File(getDataFolder(), "messages_pl.yml");
        messagesPlConfig = plFile.exists() ? YamlConfiguration.loadConfiguration(plFile) : langConfig;
    }

    private String getSenderLang(CommandSender sender) {
        if (sender instanceof Player p) {
            String pref = playerLanguages.get(p.getUniqueId());
            if (pref != null) {
                String l = pref.toLowerCase();
                if (l.equals("pl") || l.equals("de") || l.equals("en")) return l;
            }
        }
        String global = getConfig().getString("language", "en").toLowerCase();
        if (global.equals("pl") || global.equals("de")) return global;
        return "en";
    }

    private String getPlayerLang(OfflinePlayer player) {
        if (player != null) {
            String pref = playerLanguages.get(player.getUniqueId());
            if (pref != null) {
                String l = pref.toLowerCase();
                if (l.equals("pl") || l.equals("de") || l.equals("en")) return l;
            }
        }
        String global = getConfig().getString("language", "en").toLowerCase();
        if (global.equals("pl") || global.equals("de")) return global;
        return "en";
    }

    private String getNextLanguage(String current) {
        if (current == null) return "de";
        return switch (current.toLowerCase()) {
            case "en" -> "de";
            case "de" -> "pl";
            default -> "en";
        };
    }

    private String getStatusLabel(CommandSender s, boolean enabled) {
        return getMsgRaw(s, enabled ? "status_enabled" : "status_disabled");
    }

    private String getStatusLabelUpper(CommandSender s, boolean enabled) {
        return getMsgRaw(s, enabled ? "status_enabled_upper" : "status_disabled_upper");
    }

    private String getYesNo(CommandSender s, boolean val) {
        String lang = getSenderLang(s);
        if ("pl".equals(lang)) return val ? "§aTak" : "§cNie";
        if ("de".equals(lang)) return val ? "§aJa" : "§cNein";
        return val ? "§aYes" : "§cNo";
    }

    private FileConfiguration getMessageConfigForLang(String lang) {
        if ("pl".equalsIgnoreCase(lang)) return messagesPlConfig != null ? messagesPlConfig : langConfig;
        if ("de".equalsIgnoreCase(lang)) return messagesDeConfig != null ? messagesDeConfig : langConfig;
        if ("en".equalsIgnoreCase(lang)) return messagesEnConfig != null ? messagesEnConfig : langConfig;
        return langConfig;
    }

    private String getMsg(CommandSender sender, String key) {
        FileConfiguration cfg = getMessageConfigForLang(getSenderLang(sender));
        String prefix = cfg.getString("prefix", langConfig.getString("prefix", ""));
        String msg = cfg.getString(key, langConfig.getString(key, key));
        return (prefix + msg).replace("&", "§");
    }

    private String getMsg(String key) {
        CommandSender sender = currentSender.get();
        if (sender != null) {
            return getMsg(sender, key);
        }
        String prefix = langConfig.getString("prefix", "");
        String msg = langConfig.getString(key, key);
        return (prefix + msg).replace("&", "§");
    }

    private String getMsgRaw(CommandSender sender, String key) {
        FileConfiguration cfg = getMessageConfigForLang(getSenderLang(sender));
        String msg = cfg.getString(key, langConfig.getString(key, key));
        return msg.replace("&", "§");
    }

    private String getMsgRaw(OfflinePlayer player, String key) {
        FileConfiguration cfg = getMessageConfigForLang(getPlayerLang(player));
        String msg = cfg.getString(key, langConfig.getString(key, key));
        return msg.replace("&", "§");
    }

    private String getMsgRaw(Player player, String key) {
        return getMsgRaw((CommandSender) player, key);
    }

    private String getSubtitle(CommandSender sender, String key, String fallback) {
        FileConfiguration cfg = getMessageConfigForLang(getSenderLang(sender));
        return cfg.getString(key, langConfig.getString(key, fallback)).replace("&", "§");
    }


    private void logErrorToFile(String context, Exception ex) {
        getLogger().severe(context + ": " + ex.getMessage());
        try {
            File logFile = new File(getDataFolder(), "errorlogs.yml");
            if (!logFile.exists()) {
                logFile.getParentFile().mkdirs();
                logFile.createNewFile();
            }
            java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(logFile, true));
            pw.println("----- " + new java.util.Date().toString() + " -----");
            pw.println("Context: " + context);
            pw.println("Exception: " + ex.toString());
            for (StackTraceElement element : ex.getStackTrace()) {
                pw.println("  at " + element.toString());
            }
            pw.println("----------------------------------------");
            pw.close();
        } catch (Exception ignored) {}
    }

    /**
     * Updates a resource file by checking if any keys from the JAR default are missing.
     * If keys are missing, backs up the existing file to <fileName>.old and replaces it
     * with the latest version from JAR.
     */
    private void updateResourceFile(String fileName) {
        File file = new File(getDataFolder(), fileName);
        if (!file.exists()) {
            try { saveResource(fileName, false); } catch (Exception ignored) {}
            return;
        }

        try (InputStream defaultStream = getResource(fileName)) {
            if (defaultStream == null) return;

            FileConfiguration userConfig = YamlConfiguration.loadConfiguration(file);
            FileConfiguration defaultConfig = YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(defaultStream));

            boolean hasMissingKeys = false;
            for (String key : defaultConfig.getKeys(true)) {
                if (!userConfig.contains(key)) {
                    hasMissingKeys = true;
                    break;
                }
            }

            if (hasMissingKeys) {
                File oldFile = new File(file.getParentFile(), fileName + ".old");
                if (oldFile.exists()) {
                    oldFile.delete();
                }
                boolean renamed = file.renameTo(oldFile);
                if (!renamed) {
                    try {
                        java.nio.file.Files.copy(file.toPath(), oldFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } catch (Exception ignored) {}
                }
                saveResource(fileName, true);
                getLogger().info("Found missing keys in " + fileName + ". Renamed old file to " + fileName + ".old and updated " + fileName + " to the latest version.");
            }
        } catch (Exception e) {
            // File may contain YAML-incompatible characters (like % in placeholderapi.yml)
            // Just overwrite it with the latest version
            try { saveResource(fileName, true); getLogger().info("Replaced " + fileName + " (format incompatible with YAML parser)."); } catch (Exception ignored) {}
        }
    }

    private Difficulty getServerDifficulty() {
        try {
            File serverProps = new File("server.properties");
            if (!serverProps.exists()) {
                return Difficulty.NORMAL;
            }
            
            Properties props = new Properties();
            try (FileInputStream fis = new FileInputStream(serverProps)) {
                props.load(fis);
            }
            
            String diffValue = props.getProperty("difficulty", "2").toLowerCase().trim();
            Difficulty difficulty;
            
            // Try parsing as integer first (0-3)
            try {
                int diffInt = Integer.parseInt(diffValue);
                difficulty = switch(diffInt) {
                    case 0 -> Difficulty.PEACEFUL;
                    case 1 -> Difficulty.EASY;
                    case 2 -> Difficulty.NORMAL;
                    case 3 -> Difficulty.HARD;
                    default -> Difficulty.NORMAL;
                };
            } catch (NumberFormatException e) {
                // If not an integer, try parsing as string name
                difficulty = switch(diffValue) {
                    case "peaceful" -> Difficulty.PEACEFUL;
                    case "easy" -> Difficulty.EASY;
                    case "normal" -> Difficulty.NORMAL;
                    case "hard" -> Difficulty.HARD;
                    default -> Difficulty.NORMAL;
                };
            }
            return difficulty;
        } catch (Exception e) {
            getLogger().warning("Error reading server.properties: " + e.getMessage());
            return Difficulty.NORMAL;
        }
    }

    // --- LIMBO LOGIC ---

    private Location getLimboSpawn() {
        World limbo = Bukkit.getWorld(limboWorldName);
        if (limbo == null) {
            new WorldCreator(limboWorldName).createWorld();
            limbo = Bukkit.getWorld(limboWorldName);
        }
        return limbo != null ? limbo.getSpawnLocation() : Bukkit.getWorlds().getFirst().getSpawnLocation();
    }

    private void sendAllToLimboForReset() {
        stopTimer();
        limboSavedStates.clear(); // Reset clears saved states — world is being regenerated
        playersDeathLocked.clear();

        // Save all game worlds to disk before backup (preserves player modifications)
        saveGameWorlds();

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.closeInventory();
        }
        doSendAllToLimbo();
    }

    /**
     * Sends all players to limbo with delay-in countdown (used for death-reset and automatic triggers).
     */
    private void sendAllToLimboWithDelay() {
        stopTimer();
        saveGameWorlds();
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.closeInventory();
        }

        if (limboDelayIn > 0) {
            List<Player> playersToMove = new ArrayList<>(Bukkit.getOnlinePlayers());
            startCountdown(playersToMove, limboDelayIn, "limbo-countdown-in", this::doSendAllToLimbo);
        } else {
            doSendAllToLimbo();
        }
    }

    private void doSendAllToLimbo() {
        isDelayingReset = false;
        new BukkitRunnable() {
            @Override
            public void run() {
                Location spawn = getLimboSpawn();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.isDead()) p.spigot().respawn();
                    if (!p.getWorld().getName().equals(limboWorldName)) {
                        p.teleport(spawn);
                    }
                    setupLimboPlayer(p);
                }
            }
        }.runTaskLater(Main.this, 5L);
    }

    private void setupLimboPlayer(Player p) {
        p.setGameMode(GameMode.ADVENTURE);
        p.getInventory().clear();
        p.setHealth(p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue());
        p.setFoodLevel(20);
        p.setSaturation(20);
        p.setRemainingAir(p.getMaximumAir());
        p.setFireTicks(0);
        p.setFallDistance(0);
        for (PotionEffect effect : p.getActivePotionEffects()) p.removePotionEffect(effect.getType());
        p.setInvulnerable(false);
        // Reset boat flag — player will get a new boat after next reset if water spawn
        boatGivenPlayers.remove(p.getUniqueId());
    }

    private void initLimboPlayersConfig() {
        limboPlayersFile = new File(getDataFolder(), "limbo_players.yml");
        if (!limboPlayersFile.exists()) {
            try {
                if (!getDataFolder().exists()) getDataFolder().mkdirs();
                limboPlayersFile.createNewFile();
            } catch (Exception e) {
                logErrorToFile("Failed to create limbo_players.yml", e);
            }
        }
        limboPlayersConfig = YamlConfiguration.loadConfiguration(limboPlayersFile);
    }

    private void saveLimboPlayersFile() {
        if (limboPlayersConfig == null || limboPlayersFile == null) return;
        try {
            limboPlayersConfig.save(limboPlayersFile);
        } catch (Exception e) {
            logErrorToFile("Failed to save limbo_players.yml", e);
        }
    }

    private boolean hasLimboSavedState(UUID uuid) {
        return (limboPlayersConfig != null && limboPlayersConfig.contains(uuid.toString())) || limboSavedStates.containsKey(uuid);
    }

    private void clearAllLimboSavedStates() {
        limboSavedStates.clear();
        if (limboPlayersConfig != null && limboPlayersFile != null) {
            for (String key : new HashSet<>(limboPlayersConfig.getKeys(false))) {
                limboPlayersConfig.set(key, null);
            }
            saveLimboPlayersFile();
        }
    }

    private void saveLimboState(Player p) {
        Map<String, Object> state = new HashMap<>();
        state.put("world", p.getWorld().getName());
        state.put("location", p.getLocation().clone());
        state.put("health", p.getHealth());
        state.put("food", p.getFoodLevel());
        state.put("saturation", p.getSaturation());
        state.put("xp-level", p.getLevel());
        state.put("xp-progress", p.getExp());
        state.put("gamemode", p.getGameMode());
        state.put("fire-ticks", p.getFireTicks());
        state.put("inventory", p.getInventory().getContents().clone());
        state.put("armor", p.getInventory().getArmorContents().clone());
        state.put("offhand", p.getInventory().getItemInOffHand().clone());
        List<PotionEffect> effects = new ArrayList<>(p.getActivePotionEffects());
        state.put("effects", effects);
        limboSavedStates.put(p.getUniqueId(), state);

        // Persistent file save (mirroring capturePlayerStates)
        if (limboPlayersConfig != null) {
            String path = p.getUniqueId().toString();
            limboPlayersConfig.set(path + ".name", p.getName());
            limboPlayersConfig.set(path + ".world", p.getWorld().getName());
            limboPlayersConfig.set(path + ".x", p.getLocation().getX());
            limboPlayersConfig.set(path + ".y", p.getLocation().getY());
            limboPlayersConfig.set(path + ".z", p.getLocation().getZ());
            limboPlayersConfig.set(path + ".yaw", (double) p.getLocation().getYaw());
            limboPlayersConfig.set(path + ".pitch", (double) p.getLocation().getPitch());
            limboPlayersConfig.set(path + ".health", p.getHealth());
            limboPlayersConfig.set(path + ".food", p.getFoodLevel());
            limboPlayersConfig.set(path + ".saturation", (double) p.getSaturation());
            limboPlayersConfig.set(path + ".xp-level", p.getLevel());
            limboPlayersConfig.set(path + ".xp-progress", (double) p.getExp());
            limboPlayersConfig.set(path + ".gamemode", p.getGameMode().name());
            limboPlayersConfig.set(path + ".fire-ticks", p.getFireTicks());
            limboPlayersConfig.set(path + ".inventory", Arrays.asList(p.getInventory().getContents()));
            limboPlayersConfig.set(path + ".armor", Arrays.asList(p.getInventory().getArmorContents()));
            limboPlayersConfig.set(path + ".offhand", p.getInventory().getItemInOffHand());
            limboPlayersConfig.set(path + ".enderchest", Arrays.asList(p.getEnderChest().getContents()));
            List<Map<String, Object>> effectsList = new ArrayList<>();
            for (PotionEffect effect : p.getActivePotionEffects()) {
                effectsList.add(effect.serialize());
            }
            limboPlayersConfig.set(path + ".effects", effectsList);
            saveLimboPlayersFile();
        }
    }

    @SuppressWarnings("unchecked")
    private void restoreLimboState(Player p) {
        String path = p.getUniqueId().toString();
        if (limboPlayersConfig != null && limboPlayersConfig.contains(path)) {
            String worldName = limboPlayersConfig.getString(path + ".world", gameWorldName);
            World world = Bukkit.getWorld(worldName);
            if (world == null) world = Bukkit.getWorld(gameWorldName);

            if (world != null) {
                double x = limboPlayersConfig.getDouble(path + ".x");
                double y = limboPlayersConfig.getDouble(path + ".y");
                double z = limboPlayersConfig.getDouble(path + ".z");
                float yaw = (float) limboPlayersConfig.getDouble(path + ".yaw");
                float pitch = (float) limboPlayersConfig.getDouble(path + ".pitch");
                Location loc = new Location(world, x, y, z, yaw, pitch);
                Location safeLoc = getSafeLocation(loc);
                p.teleport(safeLoc != null ? safeLoc : loc);
            } else {
                World game = Bukkit.getWorld(gameWorldName);
                if (game != null) p.teleport(game.getSpawnLocation());
            }

            String fgm = limboPlayersConfig.getString(path + ".gamemode", "SURVIVAL");
            try { p.setGameMode(GameMode.valueOf(fgm)); } catch (Exception ignored) { p.setGameMode(GameMode.SURVIVAL); }

            double fhealth = limboPlayersConfig.getDouble(path + ".health", 20);
            p.setHealth(Math.min(fhealth, p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue()));
            p.setFoodLevel(limboPlayersConfig.getInt(path + ".food", 20));
            p.setSaturation((float) limboPlayersConfig.getDouble(path + ".saturation", 5));
            p.setLevel(limboPlayersConfig.getInt(path + ".xp-level", 0));
            p.setExp((float) limboPlayersConfig.getDouble(path + ".xp-progress", 0));
            p.setFireTicks(Math.max(limboPlayersConfig.getInt(path + ".fire-ticks", 0), 0));

            // Restore inventory
            p.getInventory().clear();
            List<?> finvList = limboPlayersConfig.getList(path + ".inventory");
            if (finvList != null) {
                org.bukkit.inventory.ItemStack[] contents = new org.bukkit.inventory.ItemStack[finvList.size()];
                for (int i = 0; i < finvList.size(); i++) {
                    Object item = finvList.get(i);
                    if (item instanceof org.bukkit.inventory.ItemStack) contents[i] = (org.bukkit.inventory.ItemStack) item;
                }
                p.getInventory().setContents(contents);
            }

            List<?> farmorList = limboPlayersConfig.getList(path + ".armor");
            if (farmorList != null) {
                org.bukkit.inventory.ItemStack[] armor = new org.bukkit.inventory.ItemStack[farmorList.size()];
                for (int i = 0; i < farmorList.size(); i++) {
                    Object item = farmorList.get(i);
                    if (item instanceof org.bukkit.inventory.ItemStack) armor[i] = (org.bukkit.inventory.ItemStack) item;
                }
                p.getInventory().setArmorContents(armor);
            }

            Object foffhand = limboPlayersConfig.get(path + ".offhand");
            if (foffhand instanceof org.bukkit.inventory.ItemStack) {
                p.getInventory().setItemInOffHand((org.bukkit.inventory.ItemStack) foffhand);
            }

            List<?> fenderchestList = limboPlayersConfig.getList(path + ".enderchest");
            if (fenderchestList != null) {
                org.bukkit.inventory.ItemStack[] ecContents = new org.bukkit.inventory.ItemStack[fenderchestList.size()];
                for (int i = 0; i < fenderchestList.size(); i++) {
                    Object item = fenderchestList.get(i);
                    if (item instanceof org.bukkit.inventory.ItemStack) ecContents[i] = (org.bukkit.inventory.ItemStack) item;
                }
                p.getEnderChest().setContents(ecContents);
            }

            // Restore potion effects
            for (PotionEffect effect : p.getActivePotionEffects()) {
                p.removePotionEffect(effect.getType());
            }
            List<Map<?, ?>> feffects = limboPlayersConfig.getMapList(path + ".effects");
            if (feffects != null) {
                for (Map<?, ?> effectMap : feffects) {
                    try {
                        PotionEffect effect = new PotionEffect((Map<String, Object>) effectMap);
                        p.addPotionEffect(effect);
                    } catch (Exception ignored) {}
                }
            }

            limboPlayersConfig.set(path, null);
            saveLimboPlayersFile();
            limboSavedStates.remove(p.getUniqueId());
            return;
        }

        Map<String, Object> state = limboSavedStates.remove(p.getUniqueId());
        if (state == null) return;

        Location loc = (Location) state.get("location");
        if (loc != null && loc.getWorld() != null) {
            Location safeLoc = getSafeLocation(loc);
            p.teleport(safeLoc != null ? safeLoc : loc);
        } else {
            World game = Bukkit.getWorld(gameWorldName);
            if (game != null) p.teleport(game.getSpawnLocation());
        }

        p.setGameMode((GameMode) state.get("gamemode"));
        p.getInventory().setContents((org.bukkit.inventory.ItemStack[]) state.get("inventory"));
        p.getInventory().setArmorContents((org.bukkit.inventory.ItemStack[]) state.get("armor"));
        p.getInventory().setItemInOffHand((org.bukkit.inventory.ItemStack) state.get("offhand"));
        p.setHealth(Math.min((double) state.get("health"), p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue()));
        p.setFoodLevel((int) state.get("food"));
        p.setSaturation((float) state.get("saturation"));
        p.setLevel((int) state.get("xp-level"));
        p.setExp((float) state.get("xp-progress"));
        p.setFireTicks((int) state.get("fire-ticks"));

        for (PotionEffect effect : p.getActivePotionEffects()) p.removePotionEffect(effect.getType());
        List<PotionEffect> effects = (List<PotionEffect>) state.get("effects");
        if (effects != null) {
            for (PotionEffect effect : effects) p.addPotionEffect(effect);
        }
    }

    private void toggleLimboForPlayer(Player p, CommandSender sender, int delay) {
        if (p.isDead() || playersDeathLocked.contains(p.getUniqueId())) {
            sender.sendMessage(getMsg(sender, "player-dead"));
            return;
        }

        // Skip active countdown
        if (activeCountdowns.containsKey(p.getUniqueId())) {
            skipCountdown(p);
            p.clearTitle();
        }

        if (p.getWorld().getName().equals(limboWorldName)) {
            // Leave limbo
            if (hasLimboSavedState(p.getUniqueId())) {
                currentRunParticipants.add(p.getUniqueId());
                if (delay > 0) {
                    startCountdown(p, delay, "limbo-countdown-out", () -> {
                        if (p.isOnline()) {
                            restoreLimboState(p);
                            if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "limbo-leave"));
                        }
                    });
                } else {
                    restoreLimboState(p);
                    if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "limbo-leave"));
                }
            } else if (isGameReady || isWaitingStartupInLimbo) {
                isWaitingStartupInLimbo = false;
                isGameReady = true;
                currentRunParticipants.add(p.getUniqueId());
                World game = Bukkit.getWorld(gameWorldName);
                if (game != null) {
                    if (delay > 0) {
                        Location spawn = game.getSpawnLocation();
                        startCountdown(p, delay, "limbo-countdown-out", () -> {
                            if (p.isOnline()) {
                                setupGamePlayer(p, spawn);
                                if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "game-started"));
                            }
                        });
                    } else {
                        setupGamePlayer(p, game.getSpawnLocation());
                        if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "game-started"));
                    }
                }
            }
        } else {
            // Enter limbo
            if (delay > 0) {
                startCountdown(p, delay, "limbo-countdown-in", () -> {
                    if (p.isOnline()) {
                        saveLimboState(p);
                        p.teleport(getLimboSpawn());
                        setupLimboPlayer(p);
                        sendLimboWelcomeMessage(p);
                    }
                });
            } else {
                saveLimboState(p);
                p.teleport(getLimboSpawn());
                setupLimboPlayer(p);
                sendLimboWelcomeMessage(p);
            }
        }
    }

    private void setupGamePlayer(Player p, Location spawn) {
        if (p.isDead()) p.spigot().respawn();

        Location centeredSpawn = spawn.clone();
        centeredSpawn.setX(centeredSpawn.getBlockX() + 0.5);
        centeredSpawn.setZ(centeredSpawn.getBlockZ() + 0.5);

        // Use teleportAsync for non-blocking chunk loading (Paper API)
        p.teleportAsync(centeredSpawn).thenAccept(success -> {
            if (!p.isOnline()) return;
            p.setGameMode(GameMode.SURVIVAL);
            p.getInventory().clear();
            p.setHealth(p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue());
            p.setFoodLevel(20);
            p.setSaturation(5);
            p.setExp(0);
            p.setLevel(0);
            p.setRemainingAir(p.getMaximumAir());
            p.setFireTicks(0);
            p.setFallDistance(0);
            for (PotionEffect pe : p.getActivePotionEffects()) p.removePotionEffect(pe.getType());

            p.setInvulnerable(true);
            new BukkitRunnable() { @Override public void run() { if (p.isOnline()) p.setInvulnerable(false); } }.runTaskLater(Main.this, 40L);

            Biome spawnBiome = p.getWorld().getBiome(p.getLocation().getBlockX(), p.getLocation().getBlockY(), p.getLocation().getBlockZ());
            boolean isWaterBiome = WATER_BIOMES.contains(spawnBiome.key().value().toUpperCase());

            // Give boat if water spawn or player is in/above water
            if (getConfig().getBoolean("give.boat-if-water", true)) {
                if (waterSpawnActive && isWaterBiome && !boatGivenPlayers.contains(p.getUniqueId())) {
                    p.getInventory().addItem(new org.bukkit.inventory.ItemStack(Material.OAK_BOAT));
                    boatGivenPlayers.add(p.getUniqueId());
                } else if (isWaterBiome && !boatGivenPlayers.contains(p.getUniqueId())) {
                    // Extra check: if player's spawn location is on water, give boat anyway
                    Block below = p.getLocation().getBlock().getRelative(0, -1, 0);
                    if (below.getType() == Material.WATER) {
                        p.getInventory().addItem(new org.bukkit.inventory.ItemStack(Material.OAK_BOAT));
                        boatGivenPlayers.add(p.getUniqueId());
                        waterSpawnActive = true;
                    }
                }
            }

            // Give wood if underground spawn (cave biome OR structure below surface)
            if (getConfig().getBoolean("give.wood-if-underground", true)) {
                boolean isUnderground = p.getLocation().getBlockY() < (p.getWorld().getHighestBlockYAt(p.getLocation()) - 3);
                if (isUnderground) {
                    int amount = Math.max(1, Math.min(getConfig().getInt("give.wood-amount", 5), 64));
                    p.getInventory().addItem(new org.bukkit.inventory.ItemStack(Material.OAK_LOG, amount));
                }
            }
        });
    }

    // --- COUNTDOWN SYSTEM ---

    /**
     * Starts a countdown displayed as titles on screen with sound.
     * After countdown finishes, executes the provided action.
     * Tracks per-player so it can be skipped with /wr limbo.
     */
    private void startCountdown(Collection<Player> players, int seconds, String subtitleMsg, Runnable onComplete) {
        if (seconds <= 0) {
            onComplete.run();
            return;
        }

        Set<Integer> displayAt = getDisplaySeconds(seconds);

        BukkitTask task = new BukkitRunnable() {
            int remaining = seconds;

            @Override
            public void run() {
                if (remaining <= 0) {
                    this.cancel();
                    for (Player p : players) {
                        activeCountdowns.remove(p.getUniqueId());
                    }
                    onComplete.run();
                    return;
                }

                if (displayAt.contains(remaining)) {
                    String color = remaining <= 3 ? "§c§l" : (remaining <= 5 ? "§6§l" : "§e§l");
                    for (Player p : players) {
                        if (p.isOnline()) {
                            String displaySubtitle = getSubtitle(p, subtitleMsg, subtitleMsg);
                            if (displaySubtitle.endsWith("...")) {
                                displaySubtitle = displaySubtitle.substring(0, displaySubtitle.length() - 3) + ".".repeat((100 - remaining) % 4);
                            }
                            sendTitleToPlayer(p, color + remaining, "§7" + displaySubtitle, 0, 25, 5);
                            if (remaining <= 5) {
                                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, remaining <= 3 ? 1.5f : 1.0f);
                            } else {
                                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.7f, 1.0f);
                            }
                        }
                    }
                }

                remaining--;
            }
        }.runTaskTimer(this, 0L, 20L);

        // Register for each player so /wr limbo can skip
        for (Player p : players) {
            activeCountdowns.put(p.getUniqueId(), task);
        }
    }

    private void startCountdown(Player player, int seconds, String subtitleMsg, Runnable onComplete) {
        startCountdown(Collections.singletonList(player), seconds, subtitleMsg, onComplete);
    }

    /**
     * Skips an active countdown for a player — immediately runs the completion action.
     * Returns true if a countdown was skipped.
     */
    private boolean skipCountdown(Player player) {
        BukkitTask task = activeCountdowns.remove(player.getUniqueId());
        if (task != null && !task.isCancelled()) {
            task.cancel();
            return true;
        }
        return false;
    }

    private Set<Integer> getDisplaySeconds(int total) {
        Set<Integer> set = new HashSet<>();
        if (total <= 5) {
            for (int i = 1; i <= total; i++) set.add(i);
        } else if (total <= 15) {
            set.addAll(Arrays.asList(1, 2, 3, 4, 5, 10));
        } else if (total <= 30) {
            set.addAll(Arrays.asList(1, 2, 3, 4, 5, 10, 15, 20));
        } else {
            set.addAll(Arrays.asList(1, 2, 3, 4, 5, 10, 15, 20, 30));
        }
        // Always include the start number
        set.add(total);
        return set;
    }

    // --- RESET LOGIC ---

    public void startReset() {
        if (isResetting) return;
        loadConfigValues(); // Dynamically reload config.yml edits from disk before starting reset!
        if (gameWorldName.equals(limboWorldName) || gameWorldName.equals("world")) {
            getLogger().severe("CRITICAL: game-world-name cannot be 'limbo' or 'world'!");
            return;
        }

        World currentWorld = Bukkit.getWorld(gameWorldName);
        lastSavedDifficulty = currentWorld != null ? currentWorld.getDifficulty() : getServerDifficulty();
        getConfig().set("world.difficulty", lastSavedDifficulty.name());
        saveConfig();
        captureGameRules();

        isResetting = true;
        currentRunDeaths = 0;
        isGameReady = false;
        isLimboAllActive = false;

        lastPlayerSnapshot = capturePlayerStates();
        broadcastKey("reset-started");
        sendAllToLimboForReset();

        // Step 1: Unload worlds after 20 ticks (allowing players to leave)
        new BukkitRunnable() {
            @Override
            public void run() {
                unloadGameWorlds();
                
                // Step 2: Wait 20 more ticks for Spigot background saving threads and file system to settle
                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (getConfig().getBoolean("backup.enabled")) performBackup();

                        // Next tick: delete old worlds and generate new
                        new BukkitRunnable() {
                            @Override
                            public void run() {
                                deleteWorldFolder(gameWorldName);
                                deleteWorldFolder(gameWorldName + "_nether");
                                deleteWorldFolder(gameWorldName + "_the_end");
                                resetAllPlayerDataAndProgress();

                                generateGameWorlds();
                            }
                        }.runTaskLater(Main.this, 1L);
                    }
                }.runTaskLater(Main.this, 20L);
            }
        }.runTaskLater(this, 20L);
    }

    /**
     * Manual reset with a custom delay-out (countdown in limbo before game starts).
     */
    private void startResetWithDelayOut(int customDelayOut) {
        if (isResetting) return;
        loadConfigValues();
        if (gameWorldName.equals(limboWorldName) || gameWorldName.equals("world")) {
            getLogger().severe("CRITICAL: game-world-name cannot be 'limbo' or 'world'!");
            return;
        }

        World currentWorld = Bukkit.getWorld(gameWorldName);
        lastSavedDifficulty = currentWorld != null ? currentWorld.getDifficulty() : getServerDifficulty();
        getConfig().set("world.difficulty", lastSavedDifficulty.name());
        saveConfig();
        captureGameRules();

        isResetting = true;
        isGameReady = false;

        lastPlayerSnapshot = capturePlayerStates();
        broadcastKey("reset-started");
        sendAllToLimboForReset();

        boolean hasBiomeFilter = getConfig().getBoolean("filter.enabled", true)
                && !getConfig().getString("filter.biome", "").isEmpty()
                && getConfig().getString("filter.structure", "").isEmpty();

        if (hasBiomeFilter) {
            tempCustomDelayOut = customDelayOut;
        } else {
            // Start parallel delay-out after players are in limbo (10 ticks buffer)
            new BukkitRunnable() {
                @Override
                public void run() {
                    parallelDelayOutRunning = true;
                    List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
                    if (!players.isEmpty()) {
                        startCountdown(players, customDelayOut, "limbo-countdown-out", () -> {
                            if (isGameReady) {
                                doTeleportAllToGame();
                            } else {
                                new BukkitRunnable() {
                                    @Override
                                    public void run() {
                                        if (isGameReady) {
                                            this.cancel();
                                            for (Player p : Bukkit.getOnlinePlayers()) p.clearTitle();
                                            doTeleportAllToGame();
                                        } else {
                                            for (Player p : Bukkit.getOnlinePlayers()) {
                                                String waitMsg = getSubtitle(p, "limbo-waiting", "Scanning world...");
                                                sendTitleToPlayer(p, "§e⏳", "§7" + waitMsg, 0, 30, 10);
                                            }
                                        }
                                    }
                                }.runTaskTimer(Main.this, 0L, 10L);
                            }
                        });
                    }
                }
            }.runTaskLater(this, 10L);
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                unloadGameWorlds();

                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (getConfig().getBoolean("backup.enabled")) performBackup();

                        new BukkitRunnable() {
                            @Override
                            public void run() {
                                deleteWorldFolder(gameWorldName);
                                deleteWorldFolder(gameWorldName + "_nether");
                                deleteWorldFolder(gameWorldName + "_the_end");
                                resetAllPlayerDataAndProgress();

                                generateGameWorldsInternal(hasBiomeFilter);
                            }
                        }.runTaskLater(Main.this, 1L);
                    }
                }.runTaskLater(Main.this, 20L);
            }
        }.runTaskLater(this, 20L);
    }

    /**
     * Reset triggered by automatic events (death, autoreset).
     * Uses limboDelayIn/limboDelayOut for countdown before/after.
     */
    public void startAutoTriggeredReset() {
        if (isResetting) return;
        loadConfigValues();
        if (gameWorldName.equals(limboWorldName) || gameWorldName.equals("world")) {
            getLogger().severe("CRITICAL: game-world-name cannot be 'limbo' or 'world'!");
            return;
        }

        World currentWorld = Bukkit.getWorld(gameWorldName);
        lastSavedDifficulty = currentWorld != null ? currentWorld.getDifficulty() : getServerDifficulty();
        getConfig().set("world.difficulty", lastSavedDifficulty.name());
        saveConfig();
        captureGameRules();

        isResetting = true;
        currentRunDeaths = 0;
        isDelayingReset = limboDelayIn > 0;
        isGameReady = false;

        lastPlayerSnapshot = capturePlayerStates();
        sendAllToLimboWithDelay();

        // Unload after delay-in + buffer
        long delayTicks = (limboDelayIn > 0 ? (limboDelayIn * 20L + 20L) : 20L);
        new BukkitRunnable() {
            @Override
            public void run() {
                unloadGameWorlds();

                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (getConfig().getBoolean("backup.enabled")) performBackup();

                        new BukkitRunnable() {
                            @Override
                            public void run() {
                                deleteWorldFolder(gameWorldName);
                                deleteWorldFolder(gameWorldName + "_nether");
                                deleteWorldFolder(gameWorldName + "_the_end");
                                resetAllPlayerDataAndProgress();

                                generateAutoTriggeredGameWorlds();
                            }
                        }.runTaskLater(Main.this, 1L);
                    }
                }.runTaskLater(Main.this, 20L);
            }
        }.runTaskLater(Main.this, delayTicks);
    }

    private void generateAutoTriggeredGameWorlds() {
        // Death-reset: start delay-out parallel, generate world without triggering another delay-out
        boolean hasBiomeFilter = getConfig().getBoolean("filter.enabled", true)
                && !getConfig().getString("filter.biome", "").isEmpty()
                && getConfig().getString("filter.structure", "").isEmpty();

        if (limboDelayOut > 0 && !hasBiomeFilter) {
            startParallelDelayOut();
        }
        generateGameWorldsInternal(hasBiomeFilter);
    }

    /**
     * Starts the delay-out countdown immediately (parallel with world generation).
     * When countdown finishes:
     *   - If world is ready → teleport players
     *   - If world not ready → show "Teleporting..." and wait until ready
     */
    private void startParallelDelayOut() {
        parallelDelayOutRunning = true;

        // Delay 10 ticks to ensure players have been teleported to limbo
        new BukkitRunnable() {
            @Override
            public void run() {
                List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
                if (players.isEmpty()) {
                    parallelDelayOutRunning = false;
                    return;
                }

                startCountdown(players, limboDelayOut, "limbo-countdown-out", () -> {
                    if (isGameReady) {
                        doTeleportAllToGame();
                    } else {
                        new BukkitRunnable() {
                            @Override
                            public void run() {
                                if (isGameReady) {
                                    this.cancel();
                                    for (Player p : Bukkit.getOnlinePlayers()) p.clearTitle();
                                    doTeleportAllToGame();
                                } else {
                                    for (Player p : Bukkit.getOnlinePlayers()) {
                                        String waitMsg = getSubtitle(p, "limbo-waiting", "Scanning world...");
                                        sendTitleToPlayer(p, "§e⏳", "§7" + waitMsg, 0, 30, 10);
                                    }
                                }
                            }
                        }.runTaskTimer(Main.this, 0L, 10L);
                    }
                });
            }
        }.runTaskLater(Main.this, 10L);
    }

    private void doTeleportAllToGame() {
        parallelDelayOutRunning = false;
        World game = Bukkit.getWorld(gameWorldName);
        if (game == null) return;
        Location spawn = game.getSpawnLocation();

        broadcastKey("game-started");
        for (Player p : Bukkit.getOnlinePlayers()) {
            setupGamePlayer(p, spawn);
        }
        incrementAttempts();
        resetAndStartTimer();
        isResetting = false;
        syncAllScoreboards();
    }

    /**
     * Reset triggered by autoreset timer.
     * Instant to limbo (autoreset countdown itself serves as the warning),
     * but uses delay-out when returning players to the new world.
     */
    private void startAutoResetReset() {
        if (isResetting) return;
        loadConfigValues();
        if (gameWorldName.equals(limboWorldName) || gameWorldName.equals("world")) {
            getLogger().severe("CRITICAL: game-world-name cannot be 'limbo' or 'world'!");
            return;
        }

        World currentWorld = Bukkit.getWorld(gameWorldName);
        lastSavedDifficulty = currentWorld != null ? currentWorld.getDifficulty() : getServerDifficulty();
        getConfig().set("world.difficulty", lastSavedDifficulty.name());
        saveConfig();
        captureGameRules();

        isResetting = true;
        isGameReady = false;

        lastPlayerSnapshot = capturePlayerStates();
        sendAllToLimboForReset(); // Instant — autoreset countdown was the warning

        boolean hasBiomeFilter = getConfig().getBoolean("filter.enabled", true)
                && !getConfig().getString("filter.biome", "").isEmpty()
                && getConfig().getString("filter.structure", "").isEmpty();

        // Start delay-out countdown IMMEDIATELY (parallel with world generation) if no biome filter is active
        if (limboDelayOut > 0 && !hasBiomeFilter) {
            startParallelDelayOut();
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                unloadGameWorlds();

                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (getConfig().getBoolean("backup.enabled")) performBackup();

                        new BukkitRunnable() {
                            @Override
                            public void run() {
                                deleteWorldFolder(gameWorldName);
                                deleteWorldFolder(gameWorldName + "_nether");
                                deleteWorldFolder(gameWorldName + "_the_end");
                                resetAllPlayerDataAndProgress();

                                generateGameWorldsInternal(hasBiomeFilter);
                            }
                        }.runTaskLater(Main.this, 1L);
                    }
                }.runTaskLater(Main.this, 20L);
            }
        }.runTaskLater(Main.this, 20L);
    }

    private void generateGameWorlds() {
        generateGameWorldsInternal(false);
    }

    private void finishResetProcess(World w, boolean useDelayOut) {
        if (!skipFindSafeSpawn) {
            startAsyncSafeSpawnSearch(w, () -> {
                preGenerateSpawnChunks(w, w.getSpawnLocation());
                broadcastKey("generation-complete");
                isGameReady = true;
                isWaitingStartupInLimbo = false;
                finalizeGameStart(useDelayOut);
            });
        } else {
            preGenerateSpawnChunks(w, w.getSpawnLocation());
            broadcastKey("generation-complete");
            isGameReady = true;
            isWaitingStartupInLimbo = false;
            finalizeGameStart(useDelayOut);
        }
    }

    private void generateGameWorldsInternal(boolean useDelayOut) {
        // Zapisz trudność przed usunięciem świata
        Difficulty difficulty = lastSavedDifficulty != null ? lastSavedDifficulty : getServerDifficulty();

        long seed;
        if (getConfig().getBoolean("seed.use-fixed")) {
            String s = getConfig().getString("seed.value");
            if (s == null || s.trim().isEmpty()) {
                seed = ThreadLocalRandom.current().nextLong();
                getLogger().warning("Fixed seed is enabled but seed.value is empty! Using random seed instead.");
            } else {
                try {
                    seed = Long.parseLong(s);
                } catch (NumberFormatException e) {
                    seed = s.hashCode();
                }
            }
        } else {
            seed = ThreadLocalRandom.current().nextLong();
        }

        boolean useTemplate = getConfig().getBoolean("template.enabled", false);
        File templatesFolder = getTemplateFolder();

        File sourceOverworld = null;
        File sourceNether = null;
        File sourceEnd = null;

        if (useTemplate && templatesFolder.exists() && templatesFolder.isDirectory()) {
            File[] subDirs = templatesFolder.listFiles(File::isDirectory);
            if (subDirs != null) {
                List<File> overworldCandidates = new ArrayList<>();
                List<File> netherCandidates = new ArrayList<>();
                List<File> endCandidates = new ArrayList<>();

                for (File dir : subDirs) {
                    if (new File(dir, "level.dat").exists()) {
                        String name = dir.getName().toLowerCase();
                        if (name.contains("nether")) {
                            netherCandidates.add(dir);
                        } else if (name.contains("end")) {
                            endCandidates.add(dir);
                        } else {
                            overworldCandidates.add(dir);
                        }
                    }
                }

                // Random selection from candidates
                if (!overworldCandidates.isEmpty()) {
                    sourceOverworld = overworldCandidates.get(ThreadLocalRandom.current().nextInt(overworldCandidates.size()));
                }
                if (!netherCandidates.isEmpty()) {
                    sourceNether = netherCandidates.get(ThreadLocalRandom.current().nextInt(netherCandidates.size()));
                }
                if (!endCandidates.isEmpty()) {
                    sourceEnd = endCandidates.get(ThreadLocalRandom.current().nextInt(endCandidates.size()));
                }

                if (overworldCandidates.size() > 1) {
                    getLogger().info("Multiple overworld templates found (" + overworldCandidates.size() + "). Randomly selected: " + sourceOverworld.getName());
                }
            }
        }

        boolean templateApplied = false;

        if (useTemplate && sourceOverworld != null && new File(sourceOverworld, "level.dat").exists()) {
            try {
                getLogger().info("Loading Overworld from template: " + sourceOverworld.getName() + "...");
                File destOverworld = new File(Bukkit.getWorldContainer(), gameWorldName);
                copyTemplateFolder(sourceOverworld, destOverworld);
                templateApplied = true;

                File dimNether = new File(destOverworld, "DIM-1");
                File dimEnd = new File(destOverworld, "DIM1");

                // --- Nether handling ---
                if (sourceNether != null && new File(sourceNether, "level.dat").exists()) {
                    copyTemplateFolder(sourceNether, new File(Bukkit.getWorldContainer(), gameWorldName + "_nether"));
                    getLogger().info("Loaded Nether from separate template: " + sourceNether.getName());
                    if (dimNether.exists()) {
                        deleteDirectoryRecursive(dimNether);
                    }
                } else if (dimNether.exists() && new File(dimNether, "region").exists()) {
                    File destNether = new File(Bukkit.getWorldContainer(), gameWorldName + "_nether");
                    if (!destNether.exists()) {
                        destNether.mkdirs();
                    }
                    Files.copy(new File(destOverworld, "level.dat").toPath(), new File(destNether, "level.dat").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    copyDirectory(dimNether.toPath(), destNether.toPath());
                    deleteDirectoryRecursive(dimNether);
                    getLogger().info("Successfully extracted and loaded Nether from Singleplayer template (DIM-1).");
                } else {
                    getLogger().info("No Nether template found. Generating standard Nether...");
                }

                // --- End handling ---
                if (sourceEnd != null && new File(sourceEnd, "level.dat").exists()) {
                    copyTemplateFolder(sourceEnd, new File(Bukkit.getWorldContainer(), gameWorldName + "_the_end"));
                    getLogger().info("Loaded End from separate template: " + sourceEnd.getName());
                    if (dimEnd.exists()) {
                        deleteDirectoryRecursive(dimEnd);
                    }
                } else if (dimEnd.exists() && new File(dimEnd, "region").exists()) {
                    File destEnd = new File(Bukkit.getWorldContainer(), gameWorldName + "_the_end");
                    if (!destEnd.exists()) {
                        destEnd.mkdirs();
                    }
                    Files.copy(new File(destOverworld, "level.dat").toPath(), new File(destEnd, "level.dat").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    copyDirectory(dimEnd.toPath(), destEnd.toPath());
                    deleteDirectoryRecursive(dimEnd);
                    getLogger().info("Successfully extracted and loaded End from Singleplayer template (DIM1).");
                } else {
                    getLogger().info("No End template found. Generating standard End...");
                }

                // Cleanup uid.dat files to prevent Spigot world UUID conflicts
                File uidNether = new File(Bukkit.getWorldContainer(), gameWorldName + "_nether/uid.dat");
                if (uidNether.exists()) uidNether.delete();
                File uidEnd = new File(Bukkit.getWorldContainer(), gameWorldName + "_the_end/uid.dat");
                if (uidEnd.exists()) uidEnd.delete();

            } catch (Exception e) {
                getLogger().severe("Error copying templates! Falling back to standard seed generation: " + e.getMessage());
                templateApplied = false;
            }
        } else if (useTemplate) {
            getLogger().warning("Templates option is enabled but no valid world template folder containing 'level.dat' was found in templates folder. Generating standard worlds...");
        }

        if (!templateApplied) {
            getLogger().info("Generating standard world with seed: " + seed);
        }

        injectDatapacksToWorld(gameWorldName);

        World normal = Bukkit.createWorld(new WorldCreator(gameWorldName).environment(World.Environment.NORMAL).seed(seed));
        World nether = safeCreateDimensionWorld(new WorldCreator(gameWorldName + "_nether").environment(World.Environment.NETHER).seed(seed), "Nether");
        World end = safeCreateDimensionWorld(new WorldCreator(gameWorldName + "_the_end").environment(World.Environment.THE_END).seed(seed), "The End");
        applyLocatorBarGamerule();
        applySavedGameRules(normal);
        applySavedGameRules(nether);
        applySavedGameRules(end);

        if (normal != null) normal.setDifficulty(difficulty);
        if (nether != null) nether.setDifficulty(difficulty);
        if (end != null) end.setDifficulty(difficulty);

        if (normal != null) {
            if (!templateApplied) {
                skipFindSafeSpawn = false;
                waterSpawnActive = false;
                boatGivenPlayers.clear();
                String biomeReq = getConfig().getString("filter.biome", "").toUpperCase();
                String structReq = getConfig().getString("filter.structure", "").toUpperCase();
                
                // Resolve meta-biomes (virtual groups) to all target biomes
                java.util.List<String> biomeReqs = resolveMetaBiomes(biomeReq);
                
                // Async biome search for ALL biome filters (spreads work across ticks)
                if (getConfig().getBoolean("filter.enabled", true) && !biomeReqs.isEmpty() && structReq.isEmpty()) {
                    int attempts = getConfig().getInt("filter.attempts", 5);
                    if (attempts <= 0) {
                        // 0 attempts = find biome, basic land check (few blocks), fallback water+boat
                        java.util.List<Biome> targetBiomes = new java.util.ArrayList<>();
                        for (String bReq : biomeReqs) {
                            Biome b = Registry.BIOME.get(NamespacedKey.minecraft(bReq.toLowerCase()));
                            if (b != null) targetBiomes.add(b);
                        }
                        if (!targetBiomes.isEmpty()) {
                            org.bukkit.util.BiomeSearchResult result = normal.locateNearestBiome(new Location(normal, 0, 62, 0), 2500, targetBiomes.toArray(new Biome[0]));
                            if (result != null) {
                                Location loc = result.getLocation();
                                loc.setY(62);
                                // Estimate center of biome for better positioning
                                loc = estimateBiomeCenter(normal, loc, targetBiomes.toArray(new Biome[0]));
                                // Basic land check: ±8 blocks around biome point
                                Location landSpot = null;
                                int bx = loc.getBlockX(), bz = loc.getBlockZ();

                                for (int dx = -8; dx <= 8 && landSpot == null; dx++) {
                                    for (int dz = -8; dz <= 8 && landSpot == null; dz++) {
                                        int x = bx + dx, z = bz + dz;
                                        int y = normal.getHighestBlockYAt(x, z);
                                        if (y >= 62) {
                                            Block g = normal.getBlockAt(x, y, z);
                                            if (g.getType().isSolid() && g.getType() != Material.WATER && g.getType() != Material.LAVA) {
                                                Block a1 = normal.getBlockAt(x, y + 1, z);
                                                Block a2 = normal.getBlockAt(x, y + 2, z);
                                                if (a1.getType().isAir() && a2.getType().isAir()) {
                                                    // Verify biome at spawn position
                                                    Biome spawnBiome = normal.getBiome(x, y + 1, z);
                                                    if (spawnBiome != null) {
                                                        for (String bReq : biomeReqs) {
                                                            if (spawnBiome.key().value().equalsIgnoreCase(bReq)) {
                                                                if (WATER_BIOMES.contains(bReq.toUpperCase()) && !isValidIsland(normal, x, z)) {
                                                                    break; // Not a valid island, skip this spot
                                                                }
                                                                landSpot = new Location(normal, x + 0.5, y + 1, z + 0.5);
                                                                break;
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (landSpot != null) {
                                    normal.setSpawnLocation(landSpot);
                                } else {
                                    // No land in ±8 — water spawn + boat
                                    normal.setSpawnLocation(new Location(normal, bx + 0.5, 63, bz + 0.5));
                                    waterSpawnActive = true;
                                    boatGivenPlayers.clear();
                                }
                                normal.setGameRule(GameRule.SPAWN_RADIUS, 0);
                                broadcastKey("filter-shifted", "{target}", biomeReq);
                                skipFindSafeSpawn = true;
                            } else {
                                broadcastKey("filter-failed");
                            }
                        }
                        finishResetProcess(normal, useDelayOut);
                    } else {
                        final World fw = normal;
                        final boolean fUseDelayOut = useDelayOut;
                        broadcastKey("searching_for_safe_spawn");
                        startAsyncBiomeSpawnSearch(fw, biomeReqs, () -> finishResetProcess(fw, fUseDelayOut));
                        return; // Async — rest handled in callback
                    }
                } else {
                    // Structures or no filter
                    if (!structReq.isEmpty() && getConfig().getBoolean("filter.enabled", true)) {
                        broadcastKey("searching_for_safe_spawn");
                        startAsyncStructureSpawnSearch(normal, structReq, () -> finishResetProcess(normal, useDelayOut));
                        return; // Async
                    } else {
                        applyFiltersAndShiftSpawn(normal);
                        finishResetProcess(normal, useDelayOut);
                    }
                }
            } else {
                broadcastKey("generation-complete");
                isGameReady = true;
                finalizeGameStart(useDelayOut);
            }
        }
    }

    /**
     * Finalizes game start — teleports players from limbo.
     */
    private void finalizeGameStart(boolean useDelayOut) {
        if (parallelDelayOutRunning) {
            // World generation is ready while parallel countdown in limbo is active.
            // Timer and isResetting will be handled in doTeleportAllToGame() once countdown finishes.
        } else if (useDelayOut && limboDelayOut > 0) {
            startGameForAllWithDelay();
        } else {
            startGameForAll();
            resetAndStartTimer();
            isResetting = false;
        }
    }

    /**
     * Universal async biome spawn search — works for ALL biomes.
     * Spread across ticks to avoid blocking main thread.
     * 
     * Algorithm:
     * 1. locateNearestBiome to find the biome (1 tick)
     * 2. Spiral outward from found point, checking getBiome at each position (fragment per tick)
     * 3. For each position: check biome at Y from sea level upward through solid blocks
     * 4. If found: verify biome at exact spawn position, set spawn
     * 5. If not found after full scan: shift to another biome instance and retry
     * 6. After max attempts: fallback (water+boat for water biomes, filter-failed for land)
     */


    private void startAsyncBiomeSpawnSearch(World w, java.util.List<String> biomeNames, Runnable onComplete) {
        java.util.List<Biome> targetBiomesList = new java.util.ArrayList<>();
        boolean isWaterBiomeTemp = false;
        boolean isCaveBiomeTemp = false;
        boolean isRiverLikeTemp = false;

        for (String bName : biomeNames) {
            Biome b = Registry.BIOME.get(NamespacedKey.minecraft(bName.toLowerCase()));
            if (b != null) targetBiomesList.add(b);
            if (WATER_BIOMES.contains(bName.toUpperCase())) isWaterBiomeTemp = true;
            if (CAVE_BIOMES.contains(bName.toUpperCase())) isCaveBiomeTemp = true;
            if (bName.equalsIgnoreCase("river") || bName.equalsIgnoreCase("frozen_river")) isRiverLikeTemp = true;
        }

        if (targetBiomesList.isEmpty()) {
            getLogger().warning("No valid biomes found in registry for: " + biomeNames);
            broadcastKey("filter-failed");
            onComplete.run();
            return;
        }

        final Biome[] targetBiomes = targetBiomesList.toArray(new Biome[0]);
        final boolean isWaterBiome = isWaterBiomeTemp;
        final boolean isCaveBiome = isCaveBiomeTemp;
        final boolean isRiverLike = isRiverLikeTemp;
        final int MAX_BIOME_ATTEMPTS = Math.max(1, getConfig().getInt("filter.attempts", 5));
        final int SCAN_RADIUS_CHUNKS = isRiverLike ? 60 : 30; // Max chunks radius

        new BukkitRunnable() {
            int biomeAttempt = 0;
            int searchOffsetX = 0;
            int searchOffsetZ = 0;
            
            // Chunk scanning state
            Location biomePoint = null;
            int chunkRadius = 0;
            boolean waitingForAsync = false;
            java.util.Set<String> checkedPoints = new java.util.HashSet<>();

            @Override
            public void run() {
                if (waitingForAsync) return;

                if (biomePoint != null) {
                    waitingForAsync = true;
                    int currentChunkRadius = chunkRadius;
                    
                    // Collect chunks for the current ring
                    java.util.Set<Long> requiredChunks = new java.util.HashSet<>();
                    int cx = biomePoint.getBlockX() >> 4;
                    int cz = biomePoint.getBlockZ() >> 4;
                    for (int dx = -currentChunkRadius; dx <= currentChunkRadius; dx++) {
                        for (int dz = -currentChunkRadius; dz <= currentChunkRadius; dz++) {
                            if (currentChunkRadius > 0 && Math.abs(dx) != currentChunkRadius && Math.abs(dz) != currentChunkRadius) continue;
                            requiredChunks.add(((long) (cx + dx) << 32) | ((cz + dz) & 0xFFFFFFFFL));
                        }
                    }
                    
                    java.util.List<java.util.concurrent.CompletableFuture<org.bukkit.Chunk>> futures = new java.util.ArrayList<>();
                    for (Long chunkKey : requiredChunks) {
                        futures.add(w.getChunkAtAsync((int)(chunkKey >> 32), chunkKey.intValue()));
                    }
                    
                    java.util.concurrent.CompletableFuture.allOf(futures.toArray(new java.util.concurrent.CompletableFuture[0])).thenRun(() -> {
                        Bukkit.getScheduler().runTask(Main.this, () -> {
                            // Safely capture snapshots on main thread
                            java.util.Map<Long, org.bukkit.ChunkSnapshot> snapshots = new java.util.HashMap<>();
                            for (Long chunkKey : requiredChunks) {
                                org.bukkit.Chunk chunk = w.getChunkAt((int)(chunkKey >> 32), chunkKey.intValue());
                                snapshots.put(chunkKey, chunk.getChunkSnapshot(true, true, false));
                            }
                            
                            // Offload processing to async thread
                            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                                return scanChunkSnapshots(snapshots, targetBiomes, isRiverLike, isCaveBiome, w.getMinHeight());
                            }).thenAccept(resultLoc -> {
                                Bukkit.getScheduler().runTask(Main.this, () -> {
                                    waitingForAsync = false;
                                    if (resultLoc != null) {
                                        if (isWaterBiome && !isValidIsland(w, resultLoc.getBlockX(), resultLoc.getBlockZ())) {
                                            // Reject island, continue searching in next chunk radius
                                        } else {
                                            setSpawnAndFinish(resultLoc);
                                            return;
                                        }
                                    }
                                    
                                    chunkRadius++;
                                    if (chunkRadius > SCAN_RADIUS_CHUNKS) {
                                        getLogger().info("  No valid spawn near " + biomePoint.toVector() + ". Trying next...");
                                        biomePoint = null;
                                        searchOffsetX += ((biomeAttempt % 2 == 0) ? 6000 : -6000);
                                        searchOffsetZ += ((biomeAttempt % 3 == 0) ? 4000 : -4000);
                                    }
                                });
                            });
                        });
                    });
                    return;
                }

                if (biomeAttempt >= MAX_BIOME_ATTEMPTS) {
                    if (isWaterBiome) {
                        waitingForAsync = true;
                        java.util.concurrent.CompletableFuture.supplyAsync(() -> w.locateNearestBiome(new Location(w, 0, 62, 0), 2000, targetBiomes)).thenAccept(fallback -> {
                            Bukkit.getScheduler().runTask(Main.this, () -> {
                                waitingForAsync = false;
                                if (fallback != null) {
                                    Location centerFallback = estimateBiomeCenter(w, fallback.getLocation(), targetBiomes);
                                    Location waterLoc = new Location(w, centerFallback.getBlockX() + 0.5, 63, centerFallback.getBlockZ() + 0.5);
                                    w.setSpawnLocation(waterLoc);
                                    waterSpawnActive = true;
                                    boatGivenPlayers.clear();
                                    broadcastKey("filter-shifted", "{target}", biomeNames.get(0).toUpperCase() + " (water)");
                                } else {
                                    broadcastKey("filter-failed");
                                }
                                skipFindSafeSpawn = true;
                                cancel();
                                onComplete.run();
                            });
                        });
                    } else {
                        broadcastKey("filter-failed");
                        cancel();
                        onComplete.run();
                    }
                    return;
                }

                biomeAttempt++;
                getLogger().info("Biome search " + biomeAttempt + "/" + MAX_BIOME_ATTEMPTS + " for " + biomeNames + " around " + searchOffsetX + "," + searchOffsetZ);
                waitingForAsync = true;
                
                // Staggered multi-directional search on MAIN thread (1 point per tick to avoid TPS drops)
                int dist = 3000;
                Location[] searchPoints = new Location[]{
                    new Location(w, searchOffsetX, 62, searchOffsetZ),
                    new Location(w, searchOffsetX + dist, 62, searchOffsetZ + dist),
                    new Location(w, searchOffsetX - dist, 62, searchOffsetZ + dist),
                    new Location(w, searchOffsetX + dist, 62, searchOffsetZ - dist),
                    new Location(w, searchOffsetX - dist, 62, searchOffsetZ - dist)
                };

                new BukkitRunnable() {
                    int idx = 0;
                    @Override
                    public void run() {
                        if (idx < searchPoints.length) {
                            org.bukkit.util.BiomeSearchResult found = w.locateNearestBiome(searchPoints[idx], 5000, targetBiomes);
                            if (found != null) {
                                String locKey = found.getLocation().getBlockX() + "," + found.getLocation().getBlockZ();
                                if (!checkedPoints.contains(locKey)) {
                                    checkedPoints.add(locKey);
                                    waitingForAsync = false;
                                    biomePoint = estimateBiomeCenter(w, found.getLocation(), targetBiomes);
                                    chunkRadius = 0;
                                    getLogger().info("  Found matching biome at " + biomePoint.toVector() + ". Starting fast parallel chunk scan...");
                                    this.cancel();
                                    return;
                                } else {
                                    getLogger().info("  Skipping duplicate biome point at " + locKey);
                                }
                            }
                            idx++;
                        } else {
                            waitingForAsync = false;
                            searchOffsetX += 5000;
                            searchOffsetZ += 3000;
                            this.cancel();
                        }
                    }
                }.runTaskTimer(Main.this, 1L, 1L);
            }

            private Location scanChunkSnapshots(java.util.Map<Long, org.bukkit.ChunkSnapshot> snapshots, Biome[] targetBiomes, boolean isRiverLike, boolean isCaveBiome, int minHeight) {
                for (java.util.Map.Entry<Long, org.bukkit.ChunkSnapshot> entry : snapshots.entrySet()) {
                    long key = entry.getKey();
                    int cx = (int)(key >> 32);
                    int cz = (int)key;
                    org.bukkit.ChunkSnapshot snap = entry.getValue();

                    for (int rx = 0; rx < 16; rx++) {
                        for (int rz = 0; rz < 16; rz++) {
                            int globalX = (cx << 4) + rx;
                            int globalZ = (cz << 4) + rz;

                            if (isRiverLike) {
                                Material ground = snap.getBlockType(rx, 62, rz);
                                if (ground.isSolid() && ground != Material.WATER && ground != Material.LAVA) {
                                    if (snap.getBlockType(rx, 63, rz).isAir() && snap.getBlockType(rx, 64, rz).isAir()) {
                                        Biome b = snap.getBiome(rx, 63, rz);
                                        boolean match = false;
                                        for (Biome tb : targetBiomes) {
                                            if (tb.equals(b)) { match = true; break; }
                                        }
                                        if (match) {
                                            return new Location(w, globalX + 0.5, 63, globalZ + 0.5);
                                        }
                                    }
                                }
                            } else if (isCaveBiome) {
                                int startY = 60;
                                int endY = minHeight + 3;
                                for (int y = startY; y >= endY; y--) {
                                    Biome b = snap.getBiome(rx, y, rz);
                                    boolean yMatch = false;
                                    for (Biome tb : targetBiomes) {
                                        if (tb.equals(b)) { yMatch = true; break; }
                                    }
                                    if (!yMatch) continue;

                                    Material blockHere = snap.getBlockType(rx, y, rz);
                                    if (blockHere.isAir()) {
                                        Material below = snap.getBlockType(rx, y - 1, rz);
                                        if (below.isSolid() && below != Material.WATER && below != Material.LAVA) {
                                            if (snap.getBlockType(rx, y + 1, rz).isAir()) {
                                                return new Location(w, globalX + 0.5, y, globalZ + 0.5);
                                            }
                                        }
                                    } else if (blockHere.isSolid() && blockHere != Material.WATER) {
                                        if (snap.getBlockType(rx, y + 1, rz).isAir() && snap.getBlockType(rx, y + 2, rz).isAir()) {
                                            return new Location(w, globalX + 0.5, y + 1, globalZ + 0.5);
                                        }
                                    }
                                }
                            } else {
                                // Surface biome search: check highest block in the column (surface)
                                int highestY = snap.getHighestBlockYAt(rx, rz);
                                int surfaceY = -999;
                                for (int y = highestY; y >= 62; y--) {
                                    Material mat = snap.getBlockType(rx, y, rz);
                                    if (mat.isSolid() && mat != Material.WATER && mat != Material.LAVA) {
                                        surfaceY = y;
                                        break;
                                    }
                                }
                                if (surfaceY != -999) {
                                    Material above1 = (surfaceY + 1 <= w.getMaxHeight()) ? snap.getBlockType(rx, surfaceY + 1, rz) : Material.AIR;
                                    Material above2 = (surfaceY + 2 <= w.getMaxHeight()) ? snap.getBlockType(rx, surfaceY + 2, rz) : Material.AIR;
                                    if (!above1.isSolid() && !above2.isSolid() && above1 != Material.WATER && above1 != Material.LAVA) {
                                        Biome surfaceBiome = snap.getBiome(rx, surfaceY + 1, rz);
                                        boolean biomeMatch = false;
                                        for (Biome b : targetBiomes) {
                                            if (b.equals(surfaceBiome)) {
                                                biomeMatch = true;
                                                break;
                                            }
                                        }
                                        if (biomeMatch) {
                                            return new Location(w, globalX + 0.5, surfaceY + 1, globalZ + 0.5);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                return null;
            }

            private void setSpawnAndFinish(Location loc) {
                // Safety: ensure spawn is not inside a solid block
                Block atSpawn = w.getBlockAt(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
                if (atSpawn.getType().isSolid()) {
                    for (int y = loc.getBlockY(); y < loc.getBlockY() + 10; y++) {
                        if (w.getBlockAt(loc.getBlockX(), y, loc.getBlockZ()).getType().isAir()) {
                            loc.setY(y);
                            break;
                        }
                    }
                }
                w.setSpawnLocation(loc);
                w.setGameRule(GameRule.SPAWN_RADIUS, 0);
                skipFindSafeSpawn = true;
                broadcastKey("filter-shifted", "{target}", biomeNames.get(0).toUpperCase());
                getLogger().info("Spawn set to matching biome at " + loc.toVector());
                cancel();
                onComplete.run();
            }
        }.runTaskTimer(this, 1L, 2L);
    }

    // --- LOGIKA FILTRÓW (BIOME / STRUCTURE SPAWN SHIFT) ---

    /**
     * Resolves virtual meta-biome groups to a random specific biome from the group.
     * If input is not a meta-biome, returns it unchanged.
     */
    private java.util.List<String> resolveMetaBiomes(String biome) {
        if (biome == null || biome.isEmpty()) return java.util.List.of();
        java.util.List<String> options = switch (biome) {
            case "OCEAN_ALL" -> java.util.List.of("OCEAN", "DEEP_OCEAN", "COLD_OCEAN", "DEEP_COLD_OCEAN", "FROZEN_OCEAN", "DEEP_FROZEN_OCEAN", "LUKEWARM_OCEAN", "DEEP_LUKEWARM_OCEAN", "WARM_OCEAN", "MUSHROOM_FIELDS", "BEACH", "SNOWY_BEACH", "STONY_SHORE");
            case "FOREST_ALL" -> java.util.List.of("FOREST", "BIRCH_FOREST", "DARK_FOREST", "OLD_GROWTH_BIRCH_FOREST", "OLD_GROWTH_SPRUCE_TAIGA", "FLOWER_FOREST", "CHERRY_GROVE", "PALE_GARDEN", "DAPPLED_FOREST");
            case "MOUNTAIN_ALL" -> java.util.List.of("STONY_PEAKS", "JAGGED_PEAKS", "FROZEN_PEAKS", "MEADOW", "GROVE", "SNOWY_SLOPES", "WINDSWEPT_HILLS", "WINDSWEPT_GRAVELLY_HILLS", "WINDSWEPT_FOREST");
            case "CAVE_ALL" -> java.util.List.of("DRIPSTONE_CAVES", "LUSH_CAVES", "DEEP_DARK");
            case "DESERT_ALL" -> java.util.List.of("DESERT", "BADLANDS", "ERODED_BADLANDS", "WOODED_BADLANDS");
            case "TAIGA_ALL" -> java.util.List.of("TAIGA", "OLD_GROWTH_PINE_TAIGA", "OLD_GROWTH_SPRUCE_TAIGA", "SNOWY_TAIGA");
            case "RIVER_ALL" -> java.util.List.of("RIVER", "FROZEN_RIVER");
            case "JUNGLE_ALL" -> java.util.List.of("JUNGLE", "SPARSE_JUNGLE", "BAMBOO_JUNGLE");
            case "SAVANNA_ALL" -> java.util.List.of("SAVANNA", "SAVANNA_PLATEAU", "WINDSWEPT_SAVANNA");
            case "SWAMP_ALL" -> java.util.List.of("SWAMP", "MANGROVE_SWAMP");
            case "PLAINS_ALL" -> java.util.List.of("PLAINS", "SUNFLOWER_PLAINS", "SNOWY_PLAINS", "ICE_SPIKES");
            default -> null;
        };
        if (options == null) return java.util.List.of(biome);
        getLogger().info("Meta-biome " + biome + " resolved to " + options.size() + " biomes: " + options);
        return options;
    }

    /** Biomes that are water-based or island-based and require island/shore finding */
    private static final Set<String> WATER_BIOMES = Set.of(
        "OCEAN", "DEEP_OCEAN", "COLD_OCEAN", "DEEP_COLD_OCEAN",
        "FROZEN_OCEAN", "DEEP_FROZEN_OCEAN", "LUKEWARM_OCEAN", "DEEP_LUKEWARM_OCEAN",
        "WARM_OCEAN", "RIVER", "FROZEN_RIVER", "MUSHROOM_FIELDS",
        "MANGROVE_SWAMP", "SWAMP", "BEACH", "SNOWY_BEACH", "STONY_SHORE"
    );

    /** Biomes that are underground (cave biomes) */
    private static final Set<String> CAVE_BIOMES = Set.of(
        "DRIPSTONE_CAVES", "LUSH_CAVES", "DEEP_DARK"
    );

    
    private void startAsyncStructureSpawnSearch(World w, String structName, Runnable onComplete) {
        getLogger().info("Starting search for structure: " + structName);
        
        // In Paper 1.21+, StructuresLocateEvent MUST be triggered synchronously.
        Location bestLoc = findStructureLocation(w, structName);

        if (bestLoc != null) {
            // Load chunk async to avoid lagging while generating the structure chunk
            w.getChunkAtAsync(bestLoc).thenAccept(chunk -> {
                Bukkit.getScheduler().runTask(Main.this, () -> {
                    Location structSpawn = findSafeSpawnInStructure(w, bestLoc, structName);
                    Location finalLoc = structSpawn != null ? structSpawn : new Location(w, bestLoc.getX(), w.getHighestBlockYAt(bestLoc) + 1, bestLoc.getZ());
                    w.setSpawnLocation(finalLoc);
                    w.setGameRule(GameRule.SPAWN_RADIUS, 0);
                    skipFindSafeSpawn = true;
                    broadcastKey("filter-shifted", "{target}", structName);
                    getLogger().info("Spawn shifted to structure " + structName + " at " + finalLoc.toVector());
                    onComplete.run();
                });
            });
        } else {
            broadcastKey("filter-failed");
            onComplete.run();
        }
    }

    private void applyFiltersAndShiftSpawn(World w) {
        if (!getConfig().getBoolean("filter.enabled", true)) return;

        String structReq = getConfig().getString("filter.structure", "").toUpperCase();
        String biomeReq = getConfig().getString("filter.biome", "").toUpperCase();

        if (structReq.isEmpty() && biomeReq.isEmpty()) return;

        Location bestLoc = null;
        String foundType;

        if (!structReq.isEmpty()) {
            bestLoc = findStructureLocation(w, structReq);
            foundType = structReq;
        } else if (WATER_BIOMES.contains(biomeReq)) {
            // Water biome — find land (island/shore) surrounded by this water biome
            bestLoc = findLandInWaterBiome(w, biomeReq.toLowerCase());
            foundType = biomeReq + " (island/shore)";
        } else if (CAVE_BIOMES.contains(biomeReq)) {
            // Cave biome — find safe spot underground
            bestLoc = findSpawnInCaveBiome(w, biomeReq.toLowerCase());
            foundType = biomeReq + " (underground)";
        } else {
            // Normal land biome — find with dry land verification
            bestLoc = findLandBiomeWithDryGround(w, biomeReq.toLowerCase());
            foundType = biomeReq;
        }

        if (bestLoc != null) {
            // For structures: find safe spawn inside structure (may be underground)
            if (!structReq.isEmpty()) {
                Location structSpawn = findSafeSpawnInStructure(w, bestLoc, structReq);
                if (structSpawn != null) {
                    bestLoc = structSpawn;
                } else {
                    bestLoc.setY(w.getHighestBlockYAt(bestLoc) + 1);
                }
            }
            w.setSpawnLocation(bestLoc);
            // Final biome verification at exact spawn position
            String reqBiome = biomeReq.toLowerCase();
            if (!reqBiome.isEmpty()) {
                Biome finalBiome = w.getBiome(bestLoc.getBlockX(), bestLoc.getBlockY(), bestLoc.getBlockZ());
                if (finalBiome == null || !finalBiome.key().value().equals(reqBiome)) {
                    // Biome mismatch at spawn — nudge to center of 4x4 biome grid
                    int alignedX = (bestLoc.getBlockX() >> 2 << 2) + 2; // Center of 4-block biome grid
                    int alignedZ = (bestLoc.getBlockZ() >> 2 << 2) + 2;
                    int alignedY = w.getHighestBlockYAt(alignedX, alignedZ) + 1;
                    Biome alignedBiome = w.getBiome(alignedX, alignedY, alignedZ);
                    if (alignedBiome != null && alignedBiome.key().value().equals(reqBiome)) {
                        bestLoc = new Location(w, alignedX + 0.5, alignedY, alignedZ + 0.5);
                        w.setSpawnLocation(bestLoc);
                        getLogger().info("Nudged spawn to biome grid center: " + bestLoc.toVector());
                    }
                }
            }
            broadcastKey("filter-shifted", "{target}", foundType);
            getLogger().info("Spawn shifted to " + foundType + " at " + bestLoc.toVector());
            w.setGameRule(GameRule.SPAWN_RADIUS, 0);
            skipFindSafeSpawn = true;
        } else {
            broadcastKey("filter-failed");
        }
    }

    /**
     * Finds land (island/shore) inside or adjacent to a water biome.
     * Spreads work across ticks: 1 attempt per tick to avoid blocking main thread.
     * Players wait in Limbo during the search.
     * When found (or exhausted), calls back to finalize spawn.
     */
    private Location findLandInWaterBiome(World w, String waterBiomeName) {
        Biome waterBiome = Registry.BIOME.get(NamespacedKey.minecraft(waterBiomeName));
        if (waterBiome == null) {
            getLogger().warning("Water biome not found in registry: " + waterBiomeName);
            return null;
        }

        // Land biomes that appear on islands/shores
        Biome[] landBiomes = {
            Registry.BIOME.get(NamespacedKey.minecraft("beach")),
            Registry.BIOME.get(NamespacedKey.minecraft("stony_shore")),
            Registry.BIOME.get(NamespacedKey.minecraft("snowy_beach")),
            Registry.BIOME.get(NamespacedKey.minecraft("plains")),
            Registry.BIOME.get(NamespacedKey.minecraft("forest")),
            Registry.BIOME.get(NamespacedKey.minecraft("mushroom_fields")),
            Registry.BIOME.get(NamespacedKey.minecraft("sparse_jungle"))
        };

        // 169 search points in a 13x13 grid, 700 blocks apart (-4200 to +4200)
        List<int[]> offsets = new ArrayList<>();
        for (int x = -4200; x <= 4200; x += 700) {
            for (int z = -4200; z <= 4200; z += 700) {
                offsets.add(new int[]{x, z});
            }
        }

        // Process in batches: 10 attempts per tick to balance speed vs lag
        final int BATCH_SIZE = 10;
        for (int batchStart = 0; batchStart < offsets.size(); batchStart += BATCH_SIZE) {
            int batchEnd = Math.min(batchStart + BATCH_SIZE, offsets.size());

            for (int i = batchStart; i < batchEnd; i++) {
                int[] offset = offsets.get(i);
                Location searchFrom = new Location(w, offset[0], 62, offset[1]);

                // Find the water biome — radius 800
                BiomeSearchResult waterResult = w.locateNearestBiome(searchFrom, 800, waterBiome);
                if (waterResult == null) continue;

                Location waterPoint = waterResult.getLocation();
                waterPoint.setY(62);

                // 1) Heightmap scan for land above sea level (catches islands with ocean biome)
                Location islandDirect = findLandAboveSeaLevel(w, waterPoint, 32);
                if (islandDirect != null && isLocationSurroundedByWater(w, islandDirect.getBlockX(), islandDirect.getBlockZ(), waterBiomeName)) {
                    getLogger().info("Island (heightmap) found at " + islandDirect.toVector() + " on attempt " + (i+1) + "/" + offsets.size());
                    return islandDirect;
                }

                // 2) Biome search for land biomes (islands that changed to beach/plains)
                for (Biome land : landBiomes) {
                    if (land == null) continue;
                    BiomeSearchResult landResult = w.locateNearestBiome(waterPoint, 500, land);
                    if (landResult == null) continue;

                    Location candidate = landResult.getLocation();
                    if (!NEEDS_ISLAND_VALIDATION.contains(waterBiomeName.toUpperCase())
                            || isLocationSurroundedByWater(w, candidate.getBlockX(), candidate.getBlockZ(), waterBiomeName)) {
                        getLogger().info("Island (biome) at " + candidate.toVector() + " on attempt " + (i+1) + "/" + offsets.size());
                        return candidate;
                    }
                }
            }
        }

        getLogger().warning("No island found in " + waterBiomeName + " after " + offsets.size() + " attempts. Using water fallback.");

        // FALLBACK: spawn on water + boat — force spawn ON water surface in the biome
        BiomeSearchResult fallbackResult = w.locateNearestBiome(new Location(w, 0, 62, 0), 1500, waterBiome);
        if (fallbackResult != null) {
            Location waterLoc = fallbackResult.getLocation();
            // Verify biome at spawn height is correct
            Biome biomeCheck = w.getBiome(waterLoc.getBlockX(), 63, waterLoc.getBlockZ());
            if (biomeCheck != null && biomeCheck.key().value().equals(waterBiomeName)) {
                Location spawnOnWater = new Location(w, waterLoc.getBlockX() + 0.5, 63, waterLoc.getBlockZ() + 0.5);
                getLogger().info("Fallback: spawning on water in " + waterBiomeName + " at " + spawnOnWater.toVector());
                waterSpawnActive = true;
                boatGivenPlayers.clear();
                return spawnOnWater;
            }
        }

        return null;
    }

    private boolean containsBiome(Biome[] arr, Biome b) {
        if (b == null) return false;
        for (Biome t : arr) {
            if (t.equals(b)) return true;
        }
        return false;
    }

    private boolean isValidIsland(World w, int x, int z) {
        int[] dRadius = {32, -32, 0, 0};
        int[] dZRadius = {0, 0, 32, -32};
        for (int i = 0; i < 4; i++) {
            Biome bCheck = w.getBiome(x + dRadius[i], 62, z + dZRadius[i]);
            if (bCheck == null || !WATER_BIOMES.contains(bCheck.key().value().toUpperCase())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Estimates the center of a biome by probing in 4 cardinal directions from a starting point.
     * Walks outward in each direction (step=32) until the biome changes, then averages the boundaries.
     */
    private Location estimateBiomeCenter(World w, Location start, Biome[] targetBiomes) {
        int sx = start.getBlockX();
        int sz = start.getBlockZ();
        int maxProbe = 500; // Max distance to probe in each direction
        int step = 32;

        // Find boundary in each direction
        int northZ = sz, southZ = sz, westX = sx, eastX = sx;

        // North (Z-)
        for (int z = sz; z >= sz - maxProbe; z -= step) {
            Biome b = w.getBiome(sx, 62, z);
            if (!containsBiome(targetBiomes, b)) break;
            northZ = z;
        }
        // South (Z+)
        for (int z = sz; z <= sz + maxProbe; z += step) {
            Biome b = w.getBiome(sx, 62, z);
            if (!containsBiome(targetBiomes, b)) break;
            southZ = z;
        }
        // West (X-)
        for (int x = sx; x >= sx - maxProbe; x -= step) {
            Biome b = w.getBiome(x, 62, sz);
            if (!containsBiome(targetBiomes, b)) break;
            westX = x;
        }
        // East (X+)
        for (int x = sx; x <= sx + maxProbe; x += step) {
            Biome b = w.getBiome(x, 62, sz);
            if (!containsBiome(targetBiomes, b)) break;
            eastX = x;
        }

        // Center = average of boundaries
        int centerX = (westX + eastX) / 2;
        int centerZ = (northZ + southZ) / 2;

        return new Location(w, centerX, 62, centerZ);
    }

    /** Biomes that need "surrounded by water" validation to confirm it's an island (not continent edge) */
    private static final Set<String> NEEDS_ISLAND_VALIDATION = Set.of(
        "OCEAN", "DEEP_OCEAN", "COLD_OCEAN", "DEEP_COLD_OCEAN",
        "FROZEN_OCEAN", "DEEP_FROZEN_OCEAN", "LUKEWARM_OCEAN", "DEEP_LUKEWARM_OCEAN",
        "WARM_OCEAN"
    );

    /**
     * Checks if location is surrounded by the EXACT requested water biome at Y=62.
     * Checks 4 directions (16 blocks) — all 4 must be exactly that biome.
     */
    private boolean isLocationSurroundedByWater(World w, int x, int z, String waterBiomeName) {
        try {
            org.bukkit.block.Biome waterBiome = org.bukkit.Registry.BIOME.get(org.bukkit.NamespacedKey.minecraft(waterBiomeName.toLowerCase()));
            if (waterBiome == null) return false;
            // Sprawdza asynchronicznie dystans 100 kratek bez ładowania chunków (matematycznie)
            org.bukkit.util.BiomeSearchResult result = w.locateNearestBiome(new org.bukkit.Location(w, x, 62, z), 100, waterBiome);
            return result != null;
        } catch (Exception e) {
            return false;
        }
    }


    /**
     * Searches in a small radius around a point for any block above sea level (Y > 62).
     * Uses chunk-aligned steps (every 8 blocks) for speed. Max radius is small (150 blocks).
     */
    private Location findLandAboveSeaLevel(World w, Location center, int maxRadius) {
        int cx = center.getBlockX();
        int cz = center.getBlockZ();

        for (int radius = 8; radius <= maxRadius; radius += 8) {
            for (int dx = -radius; dx <= radius; dx += 8) {
                for (int dz = -radius; dz <= radius; dz += 8) {
                    if (Math.abs(dx) < radius - 4 && Math.abs(dz) < radius - 4) continue;
                    int x = cx + dx;
                    int z = cz + dz;
                    int y = w.getHighestBlockYAt(x, z);
                    if (y >= 62) {
                        Block ground = w.getBlockAt(x, y, z);
                        if (ground.getType().isSolid() && ground.getType() != Material.WATER && ground.getType() != Material.LAVA) {
                            return new Location(w, x + 0.5, y + 1, z + 0.5);
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Finds a safe spawn point inside a cave biome (underground).
     * Locates the biome, then searches downward for a safe air pocket.
     */
    private Location findSpawnInCaveBiome(World w, String caveBiomeName) {
        Biome caveBiome = Registry.BIOME.get(NamespacedKey.minecraft(caveBiomeName));
        if (caveBiome == null) {
            getLogger().warning("Cave biome not found in registry: " + caveBiomeName);
            return null;
        }

        Location center = new Location(w, 0, 0, 0);
        BiomeSearchResult result = w.locateNearestBiome(center, 5000, caveBiome);
        if (result == null) {
            getLogger().warning("Could not find cave biome: " + caveBiomeName);
            return null;
        }

        Location cavePoint = result.getLocation();
        int cx = cavePoint.getBlockX();
        int cz = cavePoint.getBlockZ();

        // Search downward from surface to find air pocket with solid floor in cave biome
        int surfaceY = w.getHighestBlockYAt(cx, cz);
        for (int y = surfaceY - 5; y >= w.getMinHeight() + 3; y--) {
            // Check if this Y level is in the cave biome
            Biome biomeHere = w.getBiome(cx, y, cz);
            if (biomeHere == null || !biomeHere.key().value().equals(caveBiomeName)) continue;

            // Check for safe air pocket: solid below, air at feet and head
            if (isLocationSafe(w, cx, y, cz)) {
                getLogger().info("Cave spawn found in " + caveBiomeName + " at Y=" + y);
                return new Location(w, cx + 0.5, y, cz + 0.5);
            }
        }

        // Spiral outward if center column doesn't work
        for (int radius = 4; radius <= 32; radius += 4) {
            for (int dx = -radius; dx <= radius; dx += 4) {
                for (int dz = -radius; dz <= radius; dz += 4) {
                    if (Math.abs(dx) < radius - 2 && Math.abs(dz) < radius - 2) continue;
                    int x = cx + dx;
                    int z = cz + dz;
                    int sy = w.getHighestBlockYAt(x, z);
                    for (int y = sy - 5; y >= w.getMinHeight() + 3; y--) {
                        Biome biomeHere = w.getBiome(x, y, z);
                        if (biomeHere == null || !biomeHere.key().value().equals(caveBiomeName)) continue;
                        if (isLocationSafe(w, x, y, z)) {
                            getLogger().info("Cave spawn found in " + caveBiomeName + " at " + x + "," + y + "," + z);
                            return new Location(w, x + 0.5, y, z + 0.5);
                        }
                    }
                }
            }
        }

        getLogger().warning("No safe cave spawn found in " + caveBiomeName);
        return null;
    }

    /**
     * Finds a land biome AND verifies there's solid ground above water in it.
     * If first hit is underwater (like mushroom_fields on ocean floor), searches further.
     * Tries multiple locations of the biome until one with dry land is found.
     */
    private Location findLandBiomeWithDryGround(World w, String biomeName) {
        Biome targetBiome = Registry.BIOME.get(NamespacedKey.minecraft(biomeName));
        if (targetBiome == null) {
            getLogger().warning("Biome not found in registry: " + biomeName);
            return null;
        }

        // Try from multiple search centers to find different instances of this biome
        int[][] searchCenters = {{0,0},{2000,0},{-2000,0},{0,2000},{0,-2000},{3000,3000},{-3000,-3000}};

        for (int[] center : searchCenters) {
            Location searchFrom = new Location(w, center[0], 64, center[1]);
            BiomeSearchResult result = w.locateNearestBiome(searchFrom, 3000, targetBiome);
            if (result == null) continue;

            Location biomePoint = result.getLocation();
            int bx = biomePoint.getBlockX();
            int bz = biomePoint.getBlockZ();

            // Check if there's dry land at this biome location
            // First: check exact point
            int y = w.getHighestBlockYAt(bx, bz);
            if (y >= 62) {
                Block ground = w.getBlockAt(bx, y, bz);
                if (ground.getType().isSolid() && ground.getType() != Material.WATER) {
                    // Verify biome at player height
                    Biome bHere = w.getBiome(bx, y + 1, bz);
                    if (bHere != null && bHere.key().value().equals(biomeName)) {
                        return new Location(w, bx + 0.5, y + 1, bz + 0.5);
                    }
                }
            }

            // Spiral search for dry land in this biome instance (32 blocks, then wider 64)
            Location drySpot = findDryLandInBiome(w, biomePoint, biomeName, 32);
            if (drySpot != null) return drySpot;

            drySpot = findDryLandInBiome(w, biomePoint, biomeName, 64);
            if (drySpot != null) return drySpot;

            // This instance of the biome has no dry land — try next one
            getLogger().info("Biome " + biomeName + " at " + bx + "," + bz + " has no dry land. Trying next...");
        }

        // Last resort: no dry land found in any instance of this biome — return null (filter failed)
        getLogger().warning("Could not find dry land in biome: " + biomeName);
        return null;
    }

    /**
     * Searches for dry land (solid block > Y=62 with correct biome) near a point.
     */
    private Location findDryLandInBiome(World w, Location center, String biomeName, int maxRadius) {
        int cx = center.getBlockX();
        int cz = center.getBlockZ();
        int step = maxRadius <= 32 ? 2 : 4;

        for (int radius = step; radius <= maxRadius; radius += step) {
            for (int dx = -radius; dx <= radius; dx += step) {
                for (int dz = -radius; dz <= radius; dz += step) {
                    if (Math.abs(dx) < radius - step && Math.abs(dz) < radius - step) continue;
                    int x = cx + dx;
                    int z = cz + dz;
                    int y = w.getHighestBlockYAt(x, z);
                    if (y <= 62) continue;
                    Block ground = w.getBlockAt(x, y, z);
                    if (!ground.getType().isSolid() || ground.getType() == Material.WATER) continue;
                    Biome b = w.getBiome(x, y, z);
                    if (b != null && b.key().value().equals(biomeName)) {
                        return new Location(w, x + 0.5, y + 1, z + 0.5);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Finds a safe spawn point inside a structure.
     * Searches in 3D (all X,Y,Z) for characteristic blocks, then finds air pocket nearby.
     * If spawn Y < surface Y → underground → wood will be given.
     * Fallback: spawn at structure's Y coordinate.
     */
    private Location findSafeSpawnInStructure(World w, Location structLoc, String structName) {
        int sx = structLoc.getBlockX();
        int sz = structLoc.getBlockZ();
        int surfaceY = w.getHighestBlockYAt(sx, sz);

        // Characteristic blocks for this structure
        Set<Material> charBlocks = getStructureCharacteristicBlocks(structName);

        // Surface structure — just use surface
        if (charBlocks.isEmpty()) {
            return new Location(w, sx + 0.5, surfaceY + 1, sz + 0.5);
        }

        // 3D search: spiral XZ (±16), full Y range (minHeight to surface)
        for (int radius = 0; radius <= 16; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (radius > 0 && Math.abs(dx) != radius && Math.abs(dz) != radius) continue;
                    int x = sx + dx;
                    int z = sz + dz;

                    for (int y = w.getMinHeight() + 3; y <= surfaceY; y++) {
                        Block block = w.getBlockAt(x, y, z);
                        if (!charBlocks.contains(block.getType())) continue;

                        // Found structure block — search for air pocket in 3D nearby
                        Location airPocket = findAirPocketNear(w, x, y, z);
                        if (airPocket != null) {
                            return airPocket;
                        }
                    }
                }
            }
        }

        // Fallback: spawn at structure Y (estimated from locateNearestStructure)
        // Try the point itself — find any air pocket in a column at structure location
        for (int y = w.getMinHeight() + 3; y <= surfaceY; y++) {
            Block feet = w.getBlockAt(sx, y, sz);
            Block head = w.getBlockAt(sx, y + 1, sz);
            Block below = w.getBlockAt(sx, y - 1, sz);
            if (feet.getType().isAir() && head.getType().isAir()
                    && below.getType().isSolid() && below.getType() != Material.LAVA) {
                return new Location(w, sx + 0.5, y, sz + 0.5);
            }
        }

        // Ultimate fallback: surface
        return new Location(w, sx + 0.5, surfaceY + 1, sz + 0.5);
    }

    /**
     * Finds an air pocket (2 air blocks + solid floor) within ±3 blocks of a position in 3D.
     */
    private Location findAirPocketNear(World w, int cx, int cy, int cz) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    int x = cx + dx;
                    int y = cy + dy;
                    int z = cz + dz;
                    Block feet = w.getBlockAt(x, y, z);
                    Block head = w.getBlockAt(x, y + 1, z);
                    Block below = w.getBlockAt(x, y - 1, z);
                    if (feet.getType().isAir() && head.getType().isAir()
                            && below.getType().isSolid() && below.getType() != Material.LAVA
                            && below.getType() != Material.WATER) {
                        return new Location(w, x + 0.5, y, z + 0.5);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Returns characteristic blocks for a given structure type.
     * Empty set = surface structure (use surface spawn).
     */
    private Set<Material> getStructureCharacteristicBlocks(String structName) {
        return switch (structName) {
            case "STRONGHOLD" -> Set.of(Material.STONE_BRICKS, Material.MOSSY_STONE_BRICKS, Material.CRACKED_STONE_BRICKS, Material.END_PORTAL_FRAME);
            case "ANCIENT_CITY" -> Set.of(Material.DEEPSLATE_BRICKS, Material.DEEPSLATE_TILES, Material.SCULK);
            case "MINESHAFT" -> Set.of(Material.OAK_PLANKS, Material.RAIL, Material.OAK_FENCE);
            case "TRAIL_RUINS" -> Set.of(Material.MUD_BRICKS, Material.PACKED_MUD);
            case "TRIAL_CHAMBERS" -> Set.of(Material.TUFF_BRICKS, Material.OXIDIZED_COPPER, Material.TRIAL_SPAWNER);
            case "BURIED_TREASURE" -> Set.of(Material.CHEST);
            default -> Set.of(); // Surface structure — no special blocks
        };
    }

    private Location findStructureLocation(World w, String structName) {
        List<Structure> targets = getStructuresFromName(structName);
        if (targets.isEmpty()) return null;

        Location center = new Location(w, 0, 64, 0);
        int searchRadiusInChunks = 2500 / 16;

        Location bestLoc = null;
        double nearestDist = Double.MAX_VALUE;

        for (Structure struct : targets) {
            try {
                StructureSearchResult result = w.locateNearestStructure(center, struct, searchRadiusInChunks, false);
                if (result != null) {
                    double dist = result.getLocation().distance(center);
                    if (dist < nearestDist) {
                        nearestDist = dist;
                        bestLoc = result.getLocation();
                    }
                }
            } catch (Exception e) {
                getLogger().warning("Error searching structure: " + e.getMessage());
            }
        }
        return bestLoc;
    }

    private List<Structure> getStructuresFromName(String name) {
        List<Structure> list = new ArrayList<>();
        Registry<@NotNull Structure> reg = io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.STRUCTURE);

        switch (name) {
            case "VILLAGE" -> {
                addReg(list, reg, "village_plains");
                addReg(list, reg, "village_desert");
                addReg(list, reg, "village_savanna");
                addReg(list, reg, "village_snowy");
                addReg(list, reg, "village_taiga");
            }
            case "MINESHAFT" -> {
                addReg(list, reg, "mineshaft");
                addReg(list, reg, "mineshaft_mesa");
            }
            case "RUINED_PORTAL" -> {
                addReg(list, reg, "ruined_portal");
                addReg(list, reg, "ruined_portal_desert");
                addReg(list, reg, "ruined_portal_jungle");
                addReg(list, reg, "ruined_portal_swamp");
                addReg(list, reg, "ruined_portal_mountain");
                addReg(list, reg, "ruined_portal_ocean");
            }
            case "SHIPWRECK" -> {
                addReg(list, reg, "shipwreck");
                addReg(list, reg, "shipwreck_beached");
            }
            case "MANSION" -> addReg(list, reg, "mansion");
            case "STRONGHOLD" -> addReg(list, reg, "stronghold");
            case "ANCIENT_CITY" -> addReg(list, reg, "ancient_city");
            case "DESERT_PYRAMID" -> addReg(list, reg, "desert_pyramid");
            case "JUNGLE_PYRAMID" -> addReg(list, reg, "jungle_pyramid");
            case "SWAMP_HUT" -> addReg(list, reg, "swamp_hut");
            case "IGLOO" -> addReg(list, reg, "igloo");
            case "PILLAGER_OUTPOST" -> addReg(list, reg, "pillager_outpost");
            case "MONUMENT" -> addReg(list, reg, "monument");
            case "TRAIL_RUINS" -> addReg(list, reg, "trail_ruins");
            case "ABANDONED_CAMP" -> addReg(list, reg, "abandoned_camp");
            case "VILLAGE_PLAINS" -> addReg(list, reg, "village_plains");
            case "VILLAGE_DESERT" -> addReg(list, reg, "village_desert");
            case "VILLAGE_TAIGA" -> addReg(list, reg, "village_taiga");
            case "VILLAGE_SNOWY" -> addReg(list, reg, "village_snowy");
            case "VILLAGE_SAVANNA" -> addReg(list, reg, "village_savanna");

            default -> addReg(list, reg, name.toLowerCase());
        }
        return list;
    }

    private void addReg(List<Structure> list, Registry<@NotNull Structure> reg, String key) {
        Structure s = reg.get(NamespacedKey.minecraft(key));
        if (s != null) list.add(s);
    }

    private World safeCreateDimensionWorld(WorldCreator creator, String dimensionLabel) {
        try {
            return Bukkit.createWorld(creator);
        } catch (IllegalStateException e) {
            if (e.getMessage() != null && e.getMessage().contains("Missing configured level stem")) {
                String mainWorld = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
                getLogger().warning("Could not load " + dimensionLabel + " world '" + creator.name()
                        + "' because the main world ('" + mainWorld + "') is missing its dimension definition (" + e.getMessage() + ").");
                File paper26GenSettings = new File(Bukkit.getWorldContainer(),
                        mainWorld + "/dimensions/minecraft/overworld/data/minecraft/world_gen_settings.dat");
                if (paper26GenSettings.exists()) {
                    getLogger().warning("WorldReset will continue without " + dimensionLabel
                            + ". To restore it, back up and remove '" + mainWorld
                            + "/dimensions/minecraft/overworld/data/minecraft/world_gen_settings.dat' and restart the server.");
                } else {
                    getLogger().warning("WorldReset will continue without " + dimensionLabel
                            + ". To restore it, check Nether/End settings in server.properties/bukkit.yml and dimension data in '"
                            + mainWorld + "/level.dat'.");
                }
                return null;
            }
            getLogger().severe("Failed to load " + dimensionLabel + " world '" + creator.name() + "': " + e.getMessage());
            return null;
        } catch (Exception e) {
            getLogger().severe("Failed to load " + dimensionLabel + " world '" + creator.name() + "': " + e.getMessage());
            return null;
        }
    }

    private void loadGameWorlds() {
        World normal = new WorldCreator(gameWorldName).environment(World.Environment.NORMAL).createWorld();
        World nether = safeCreateDimensionWorld(new WorldCreator(gameWorldName + "_nether").environment(World.Environment.NETHER), "Nether");
        World end = safeCreateDimensionWorld(new WorldCreator(gameWorldName + "_the_end").environment(World.Environment.THE_END), "The End");
        applyLocatorBarGamerule();
        applySavedGameRules(normal);
        applySavedGameRules(nether);
        applySavedGameRules(end);
        
        // Ustaw trudność: najpierw ze starego świata (config), potem z server.properties, fallback na NORMAL
        Difficulty targetDiff = getServerDifficulty();
        String diffStr = getConfig().getString("world.difficulty", "").toLowerCase();
        if (!diffStr.isEmpty()) {
            try {
                targetDiff = Difficulty.valueOf(diffStr.toUpperCase());
            } catch (IllegalArgumentException ignored) {}
        }
        if (normal != null) normal.setDifficulty(targetDiff);
        if (nether != null) nether.setDifficulty(targetDiff);
        if (end != null) end.setDifficulty(targetDiff);
    }

    private void saveGameWorlds() {
        World overworld = Bukkit.getWorld(gameWorldName);
        World nether = Bukkit.getWorld(gameWorldName + "_nether");
        World end = Bukkit.getWorld(gameWorldName + "_the_end");
        if (overworld != null) overworld.save();
        if (nether != null) nether.save();
        if (end != null) end.save();
    }

    private void unloadGameWorlds() {
        unloadWorld(gameWorldName + "_the_end");
        unloadWorld(gameWorldName + "_nether");
        unloadWorld(gameWorldName);
        System.gc(); // Force Garbage Collector to release locked file handles on Windows
    }

    private void unloadWorld(String name) {
        World w = Bukkit.getWorld(name);
        if (w != null) {
            boolean success = Bukkit.unloadWorld(w, false);
            if (!success) {
                getLogger().warning("Could not unload world: " + name + "! Force-saving and trying again...");
                w.save();
                Bukkit.unloadWorld(w, false);
            } else {
                getLogger().info("Successfully unloaded world: " + name);
            }
        }
    }

    public void startGameForAll() {
        World game = Bukkit.getWorld(gameWorldName);
        if (game == null) {
            loadGameWorlds();
            game = Bukkit.getWorld(gameWorldName);
            if(game == null) return;
        }
        Location spawn = game.getSpawnLocation();

        broadcastKey("game-started");
        for (Player p : Bukkit.getOnlinePlayers()) {
            setupGamePlayer(p, spawn);
        }
        incrementAttempts();
        syncAllScoreboards();
    }

    private void startGameForAllWithDelay() {
        World game = Bukkit.getWorld(gameWorldName);
        if (game == null) {
            loadGameWorlds();
            game = Bukkit.getWorld(gameWorldName);
            if (game == null) return;
        }
        Location spawn = game.getSpawnLocation();

        List<Player> playersInLimbo = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().getName().equals(limboWorldName)) {
                playersInLimbo.add(p);
            }
        }

        int delay = tempCustomDelayOut != -1 ? tempCustomDelayOut : limboDelayOut;
        tempCustomDelayOut = -1; // reset

        if (!playersInLimbo.isEmpty()) {
            Location finalSpawn = spawn;
            startCountdown(playersInLimbo, delay, "limbo-countdown-out", () -> {
                broadcastKey("game-started");
                for (Player p : Bukkit.getOnlinePlayers()) {
                    setupGamePlayer(p, finalSpawn);
                }
                incrementAttempts();
                resetAndStartTimer();
                isResetting = false;
                syncAllScoreboards();
            });
        } else {
            broadcastKey("game-started");
            for (Player p : Bukkit.getOnlinePlayers()) {
                setupGamePlayer(p, spawn);
            }
            incrementAttempts();
            resetAndStartTimer();
            isResetting = false;
            syncAllScoreboards();
        }
    }

    /**
     * Pre-generates a 5x5 chunk grid (80x80 blocks) around spawn location asynchronously.
     * Uses Paper's getChunkAtAsync to avoid blocking the main thread during chunk generation.
     * This ensures chunks are ready before players teleport, preventing lag spikes.
     */
    private void preGenerateSpawnChunks(World w, Location spawn) {
        int centerChunkX = spawn.getBlockX() >> 4;
        int centerChunkZ = spawn.getBlockZ() >> 4;
        int radius = 2; // 5x5 grid = radius 2 from center

        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                futures.add(w.getChunkAtAsync(centerChunkX + dx, centerChunkZ + dz));
            }
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenRun(() -> {
            getLogger().info("Pre-generated " + futures.size() + " chunks around spawn (" + centerChunkX + ", " + centerChunkZ + ")");
        });
    }

    private void startAsyncSafeSpawnSearch(World w, Runnable onComplete) {
        Location spawn = w.getSpawnLocation();
        waterSpawnActive = false;
        boatGivenPlayers.clear();

        int cx = spawn.getBlockX() >> 4;
        int cz = spawn.getBlockZ() >> 4;
        
        java.util.List<java.util.concurrent.CompletableFuture<org.bukkit.Chunk>> initialFutures = new java.util.ArrayList<>();
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                initialFutures.add(w.getChunkAtAsync(cx + dx, cz + dz));
            }
        }

        java.util.concurrent.CompletableFuture.allOf(initialFutures.toArray(new java.util.concurrent.CompletableFuture[0])).thenRun(() -> {
            Bukkit.getScheduler().runTask(Main.this, () -> {
                Location safe = getSafeLocation(spawn);
                if (safe != null) {
                    w.setSpawnLocation(safe);
                    w.setGameRule(GameRule.SPAWN_RADIUS, 0);
                    getLogger().info("Safe spawn found nearby at: " + safe.toVector());
                    onComplete.run();
                    return;
                }

                Location nearby = findLandNear(w, spawn, 100);
                if (nearby != null) {
                    w.setSpawnLocation(nearby);
                    w.setGameRule(GameRule.SPAWN_RADIUS, 0);
                    getLogger().info("Safe spawn found via spiral search at: " + nearby.toVector());
                    onComplete.run();
                    return;
                }

                java.util.concurrent.CompletableFuture.supplyAsync(() -> findLandViaBiomeSearch(w, spawn, 10000)).thenAccept(landLoc -> {
                    Bukkit.getScheduler().runTask(Main.this, () -> {
                        if (landLoc != null) {
                            int bcx = landLoc.getBlockX() >> 4;
                            int bcz = landLoc.getBlockZ() >> 4;
                            java.util.List<java.util.concurrent.CompletableFuture<org.bukkit.Chunk>> bFutures = new java.util.ArrayList<>();
                            for (int dx = -4; dx <= 4; dx++) {
                                for (int dz = -4; dz <= 4; dz++) {
                                    bFutures.add(w.getChunkAtAsync(bcx + dx, bcz + dz));
                                }
                            }
                            java.util.concurrent.CompletableFuture.allOf(bFutures.toArray(new java.util.concurrent.CompletableFuture[0])).thenRun(() -> {
                                Bukkit.getScheduler().runTask(Main.this, () -> {
                                    Location safeLand = getSafeLocation(landLoc);
                                    if (safeLand != null) {
                                        w.setSpawnLocation(safeLand);
                                        w.setGameRule(GameRule.SPAWN_RADIUS, 0);
                                        getLogger().info("Safe spawn found via biome search at: " + safeLand.toVector());
                                        onComplete.run();
                                        return;
                                    }
                                    
                                    Location nearBiome = findLandNear(w, landLoc, 64);
                                    if (nearBiome != null) {
                                        w.setSpawnLocation(nearBiome);
                                        w.setGameRule(GameRule.SPAWN_RADIUS, 0);
                                        getLogger().info("Safe spawn found near biome hit at: " + nearBiome.toVector());
                                        onComplete.run();
                                        return;
                                    }
                                    
                                    finalizeSafeSpawnFallback(w, spawn);
                                    onComplete.run();
                                });
                            });
                        } else {
                            finalizeSafeSpawnFallback(w, spawn);
                            onComplete.run();
                        }
                    });
                });
            });
        });
    }

    private void finalizeSafeSpawnFallback(World w, Location spawn) {
        int x = spawn.getBlockX();
        int z = spawn.getBlockZ();
        int y = w.getHighestBlockYAt(x, z);
        w.setSpawnLocation(new Location(w, x + 0.5, y + 1, z + 0.5));
        getLogger().info("No land found via biome search. Spawning on water (boat will be given).");
        waterSpawnActive = true;
        boatGivenPlayers.clear();
        w.setGameRule(GameRule.SPAWN_RADIUS, 0);
        getLogger().info("Spawn finalized at: " + w.getSpawnLocation().toVector());
    }

    /**
     * Uses locateNearestBiome API to find land biomes near a point.
     * Much faster than block-by-block iteration — queries noise maps directly.
     */
    private Location findLandViaBiomeSearch(World w, Location center, int radius) {
        try {
            // Search for coastal/land biomes from the given center point
            Biome[] landBiomes = {
                Registry.BIOME.get(NamespacedKey.minecraft("beach")),
                Registry.BIOME.get(NamespacedKey.minecraft("stony_shore")),
                Registry.BIOME.get(NamespacedKey.minecraft("plains")),
                Registry.BIOME.get(NamespacedKey.minecraft("forest")),
                Registry.BIOME.get(NamespacedKey.minecraft("snowy_beach")),
                Registry.BIOME.get(NamespacedKey.minecraft("mushroom_fields"))
            };

            // Filter nulls (in case registry doesn't have some on older versions)
            List<Biome> validBiomes = new ArrayList<>();
            for (Biome b : landBiomes) {
                if (b != null) validBiomes.add(b);
            }
            if (validBiomes.isEmpty()) return null;

            // Use large horizontal interval for speed — we don't need block precision here
            for (Biome target : validBiomes) {
                BiomeSearchResult result = w.locateNearestBiome(center, radius, target);
                if (result != null) {
                    Location loc = result.getLocation();
                    loc.setY(w.getHighestBlockYAt(loc.getBlockX(), loc.getBlockZ()) + 1);
                    return loc;
                }
            }
        } catch (Throwable e) {
            getLogger().warning("Biome search failed: " + e.getMessage());
        }
        return null;
    }

    /**
     * Searches for solid land near a location, spiraling outward.
     */
    private Location findLandNear(World w, Location center, int maxRadius) {
        int cx = center.getBlockX();
        int cz = center.getBlockZ();

        for (int radius = 4; radius <= maxRadius; radius += 4) {
            for (int dx = -radius; dx <= radius; dx += 2) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    if (Math.abs(dx) < radius - 2 && Math.abs(dz) < radius - 2) continue;
                    int x = cx + dx;
                    int z = cz + dz;
                    int y = w.getHighestBlockYAt(x, z);
                    if (y > w.getMinHeight() + 1 && isLocationSafe(w, x, y + 1, z)) {
                        return new Location(w, x + 0.5, y + 1, z + 0.5, center.getYaw(), center.getPitch());
                    }
                }
            }
        }
        return null;
    }

    /**
     * Returns a safe location near the given location.
     * Checks: not void, not in lava, not in fire, not in mid-air (>4 blocks fall),
     * not on damaging blocks (cactus, magma, campfire, berry bush).
     * Searches upward first, then in a spiral around.
     */
    private Location getSafeLocation(Location original) {
        if (original == null || original.getWorld() == null) return null;
        World w = original.getWorld();
        int ox = original.getBlockX();
        int oz = original.getBlockZ();

        // Try the original position first
        if (isLocationSafe(w, ox, original.getBlockY(), oz)) {
            return new Location(w, ox + 0.5, original.getBlockY(), oz + 0.5, original.getYaw(), original.getPitch());
        }

        // Try directly above (highest block at same X/Z)
        int highY = w.getHighestBlockYAt(ox, oz);
        if (highY > w.getMinHeight() && isLocationSafe(w, ox, highY + 1, oz)) {
            return new Location(w, ox + 0.5, highY + 1, oz + 0.5, original.getYaw(), original.getPitch());
        }

        // Spiral search around original position
        for (int radius = 1; radius <= 32; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.abs(dx) != radius && Math.abs(dz) != radius) continue; // Only border
                    int x = ox + dx;
                    int z = oz + dz;
                    int y = w.getHighestBlockYAt(x, z) + 1;
                    if (y > w.getMinHeight() + 1 && isLocationSafe(w, x, y, z)) {
                        return new Location(w, x + 0.5, y, z + 0.5, original.getYaw(), original.getPitch());
                    }
                }
            }
        }

        // Fallback: highest block at original position
        if (highY > w.getMinHeight()) {
            return new Location(w, ox + 0.5, highY + 1, oz + 0.5, original.getYaw(), original.getPitch());
        }

        return null; // Truly no safe spot found
    }

    private boolean isLocationSafe(World w, int x, int y, int z) {
        if (y <= w.getMinHeight() + 1) return false; // Void
        Block feet = w.getBlockAt(x, y, z);
        Block below = w.getBlockAt(x, y - 1, z);
        Block head = w.getBlockAt(x, y + 1, z);

        Material belowType = below.getType();
        Material feetType = feet.getType();
        Material headType = head.getType();

        // Must have solid ground below (no water — player should spawn on land)
        if (!belowType.isSolid()) return false;

        // Feet and head must be passable (air, water — not lava, not solid)
        if (feetType == Material.LAVA || headType == Material.LAVA) return false;
        if (feetType == Material.FIRE || headType == Material.FIRE) return false;
        if (feetType.isSolid() || headType.isSolid()) return false;

        // Dangerous blocks below
        if (belowType == Material.LAVA || belowType == Material.MAGMA_BLOCK
                || belowType == Material.CACTUS || belowType == Material.CAMPFIRE
                || belowType == Material.SOUL_CAMPFIRE || belowType == Material.SWEET_BERRY_BUSH
                || belowType == Material.FIRE || belowType == Material.POINTED_DRIPSTONE) return false;

        return true;
    }

    private void performBackup() {
        broadcastKey("backup-start");

        // Force save all online players' data, stats, and advancements to disk before copying
        try {
            Bukkit.savePlayers();
        } catch (Exception e) {
            getLogger().warning("Failed to save player data before backup: " + e.getMessage());
        }

        String timestamp = new SimpleDateFormat("dd-MM-yyyy_HH-mm-ss").format(new Date());
        File backupsDir = new File(getDataFolder().getParentFile().getParentFile(), getConfig().getString("backup.folder", "backups"));
        File currentBackupDir = new File(backupsDir, timestamp);
        if (!currentBackupDir.mkdirs()) {}
        copyWorldToBackup(gameWorldName, currentBackupDir);
        copyWorldToBackup(gameWorldName + "_nether", currentBackupDir);
        copyWorldToBackup(gameWorldName + "_the_end", currentBackupDir);

        // Copy playerdata, stats, advancements, data from the main world
        String mainWorldName = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
        File mainWorldDir = new File(Bukkit.getWorldContainer(), mainWorldName);
        copyWorldSubfolderToBackup(getPlayerDataFolder(mainWorldDir), new File(currentBackupDir, "playerdata"));
        copyWorldSubfolderToBackup(getStatsFolder(mainWorldDir), new File(currentBackupDir, "stats"));
        copyWorldSubfolderToBackup(getAdvancementsFolder(mainWorldDir), new File(currentBackupDir, "advancements"));
        copyWorldSubfolderToBackup(new File(mainWorldDir, "data"), new File(currentBackupDir, "data"));

        // Save player states from snapshot (captured before limbo teleport)
        if (lastPlayerSnapshot != null) {
            try {
                lastPlayerSnapshot.save(new File(currentBackupDir, "players.yml"));
            } catch (Exception e) {
                getLogger().warning("Failed to save player states to backup: " + e.getMessage());
            }
        }

        manageBackupLimit(backupsDir);
    }

    /**
     * Captures current player states into a YamlConfiguration (in memory).
     * Called before players are moved to limbo.
     */
    private FileConfiguration capturePlayerStates() {
        FileConfiguration playersYml = new YamlConfiguration();

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().getName().equals(limboWorldName)) continue;
            if (!p.getWorld().getName().contains(gameWorldName)) continue;

            String path = p.getUniqueId().toString();
            playersYml.set(path + ".name", p.getName());
            playersYml.set(path + ".world", p.getWorld().getName());
            playersYml.set(path + ".x", p.getLocation().getX());
            playersYml.set(path + ".y", p.getLocation().getY());
            playersYml.set(path + ".z", p.getLocation().getZ());
            playersYml.set(path + ".yaw", (double) p.getLocation().getYaw());
            playersYml.set(path + ".pitch", (double) p.getLocation().getPitch());
            playersYml.set(path + ".health", p.getHealth());
            playersYml.set(path + ".max-health", p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue());
            playersYml.set(path + ".food", p.getFoodLevel());
            playersYml.set(path + ".saturation", (double) p.getSaturation());
            playersYml.set(path + ".xp-level", p.getLevel());
            playersYml.set(path + ".xp-progress", (double) p.getExp());
            playersYml.set(path + ".gamemode", p.getGameMode().name());
            playersYml.set(path + ".fire-ticks", p.getFireTicks());

            // Inventory (Bukkit serialization)
            playersYml.set(path + ".inventory", Arrays.asList(p.getInventory().getContents()));
            playersYml.set(path + ".armor", Arrays.asList(p.getInventory().getArmorContents()));
            playersYml.set(path + ".offhand", p.getInventory().getItemInOffHand());
            playersYml.set(path + ".enderchest", Arrays.asList(p.getEnderChest().getContents()));

            // Potion effects
            List<Map<String, Object>> effects = new ArrayList<>();
            for (PotionEffect effect : p.getActivePotionEffects()) {
                effects.add(effect.serialize());
            }
            playersYml.set(path + ".effects", effects);
        }

        return playersYml;
    }

    private void restorePlayerStates(File backupDir) {
        File playersFile = new File(backupDir, "players.yml");
        if (!playersFile.exists()) return;

        try {
            FileConfiguration playersYml = YamlConfiguration.loadConfiguration(playersFile);

            for (Player p : Bukkit.getOnlinePlayers()) {
                String path = p.getUniqueId().toString();
                if (!playersYml.contains(path)) continue;

                // Restore location
                String worldName = playersYml.getString(path + ".world", gameWorldName);
                World world = Bukkit.getWorld(worldName);
                if (world == null) world = Bukkit.getWorld(gameWorldName);
                if (world == null) continue;

                double x = playersYml.getDouble(path + ".x");
                double y = playersYml.getDouble(path + ".y");
                double z = playersYml.getDouble(path + ".z");
                float yaw = (float) playersYml.getDouble(path + ".yaw");
                float pitch = (float) playersYml.getDouble(path + ".pitch");
                Location loc = new Location(world, x, y, z, yaw, pitch);

                if (p.isDead()) p.spigot().respawn();

                // Delay restore by 2 ticks if player was dead (let respawn process first)
                boolean wasDead = p.getHealth() <= 0 || p.isDead();
                final Player fp = p;
                final Location floc = loc;
                final double fhealth = Math.max(playersYml.getDouble(path + ".health", 20), fp.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue() / 2); // Min half HP
                final int ffood = Math.max(playersYml.getInt(path + ".food", 20), 10); // Min half food (10/20)
                final float fsat = (float) playersYml.getDouble(path + ".saturation", 5);
                final int flevel = playersYml.getInt(path + ".xp-level", 0);
                final float fxp = (float) playersYml.getDouble(path + ".xp-progress", 0);
                final int ffire = playersYml.getInt(path + ".fire-ticks", 0);
                final String fgm = playersYml.getString(path + ".gamemode", "SURVIVAL");
                final List<?> finvList = playersYml.getList(path + ".inventory");
                final List<?> farmorList = playersYml.getList(path + ".armor");
                final Object foffhand = playersYml.get(path + ".offhand");
                final List<?> fenderchestList = playersYml.getList(path + ".enderchest");
                final List<Map<?, ?>> feffects = playersYml.getMapList(path + ".effects");

                Runnable restoreAction = () -> {
                    if (!fp.isOnline()) return;
                    Location safeLoc = getSafeLocation(floc);
                    fp.teleport(safeLoc != null ? safeLoc : floc);

                    try { fp.setGameMode(GameMode.valueOf(fgm)); } catch (Exception ignored) { fp.setGameMode(GameMode.SURVIVAL); }
                    fp.setHealth(Math.min(fhealth, fp.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue()));
                    fp.setFoodLevel(ffood);
                    fp.setSaturation(fsat);
                    fp.setLevel(flevel);
                    fp.setExp(fxp);
                    fp.setFireTicks(Math.max(ffire, 0));

                    // Restore inventory
                    fp.getInventory().clear();
                    if (finvList != null) {
                        org.bukkit.inventory.ItemStack[] contents = new org.bukkit.inventory.ItemStack[finvList.size()];
                        for (int i = 0; i < finvList.size(); i++) {
                            Object item = finvList.get(i);
                            if (item instanceof org.bukkit.inventory.ItemStack) contents[i] = (org.bukkit.inventory.ItemStack) item;
                        }
                        fp.getInventory().setContents(contents);
                    }
                    if (farmorList != null) {
                        org.bukkit.inventory.ItemStack[] armor = new org.bukkit.inventory.ItemStack[farmorList.size()];
                        for (int i = 0; i < farmorList.size(); i++) {
                            Object item = farmorList.get(i);
                            if (item instanceof org.bukkit.inventory.ItemStack) armor[i] = (org.bukkit.inventory.ItemStack) item;
                        }
                        fp.getInventory().setArmorContents(armor);
                    }
                    if (foffhand instanceof org.bukkit.inventory.ItemStack) {
                        fp.getInventory().setItemInOffHand((org.bukkit.inventory.ItemStack) foffhand);
                    }

                    // Restore Ender Chest
                    fp.getEnderChest().clear();
                    if (fenderchestList != null) {
                        org.bukkit.inventory.ItemStack[] ecContents = new org.bukkit.inventory.ItemStack[fenderchestList.size()];
                        for (int i = 0; i < fenderchestList.size(); i++) {
                            Object item = fenderchestList.get(i);
                            if (item instanceof org.bukkit.inventory.ItemStack) ecContents[i] = (org.bukkit.inventory.ItemStack) item;
                        }
                        fp.getEnderChest().setContents(ecContents);
                    }

                    // Restore potion effects
                    for (PotionEffect effect : fp.getActivePotionEffects()) fp.removePotionEffect(effect.getType());
                    if (feffects != null) {
                        for (Map<?, ?> map : feffects) {
                            try {
                                Map<String, Object> effectMap = new HashMap<>();
                                for (Map.Entry<?, ?> entry : map.entrySet()) {
                                    effectMap.put(entry.getKey().toString(), entry.getValue());
                                }
                                fp.addPotionEffect(new PotionEffect(effectMap));
                            } catch (Exception ignored) {}
                        }
                    }

                    // Restore stats and advancements from backup
                    applyPlayerStatsFromBackup(fp, new File(backupDir, "stats"));
                    applyPlayerAdvancementsFromBackup(fp, new File(backupDir, "advancements"));

                    // Grant brief invulnerability
                    fp.setInvulnerable(true);
                    new BukkitRunnable() { @Override public void run() { if (fp.isOnline()) fp.setInvulnerable(false); } }.runTaskLater(Main.this, 60L);
                };

                if (wasDead) {
                    new BukkitRunnable() { @Override public void run() { restoreAction.run(); } }.runTaskLater(Main.this, 2L);
                } else {
                    restoreAction.run();
                }
            }
        } catch (Exception e) {
            getLogger().warning("Failed to restore player states: " + e.getMessage());
        }
    }

    private void copyWorldToBackup(String worldName, File backupDir) {
        File legacyFolder = new File(Bukkit.getWorldContainer(), worldName);
        if (legacyFolder.exists()) {
            try { copyDirectory(legacyFolder.toPath(), new File(backupDir, worldName).toPath()); } catch (IOException ignored) {}
        }
        
        if (!Bukkit.getWorlds().isEmpty()) {
            String mainWorldName = Bukkit.getWorlds().getFirst().getName();
            File migratedFolder = new File(Bukkit.getWorldContainer(), mainWorldName + "/dimensions/minecraft/" + worldName);
            if (migratedFolder.exists()) {
                try { copyDirectory(migratedFolder.toPath(), new File(backupDir, worldName).toPath()); } catch (IOException ignored) {}
            }
        }

        // Ensure level.dat is included (Paper keeps it only in main world folder)
        File backupWorldDir = new File(backupDir, worldName);
        if (backupWorldDir.exists() && !new File(backupWorldDir, "level.dat").exists()) {
            String mainWorldName = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
            File mainLevelDat = new File(Bukkit.getWorldContainer(), mainWorldName + "/level.dat");
            if (mainLevelDat.exists()) {
                try {
                    Files.copy(mainLevelDat.toPath(), new File(backupWorldDir, "level.dat").toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {}
            }
        }
    }
    private void copyDirectory(Path source, Path target) throws IOException { Files.walkFileTree(source, new SimpleFileVisitor<>() {
        @Override
        public @NotNull FileVisitResult preVisitDirectory(@NotNull Path dir, @NotNull BasicFileAttributes attrs) throws IOException {
            Path targetDir = target.resolve(source.relativize(dir));
            if (!Files.exists(targetDir)) Files.createDirectory(targetDir);
            return FileVisitResult.CONTINUE;
        }

        @Override
        public @NotNull FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attrs) throws IOException {
            if (!file.getFileName().toString().equals("session.lock")) {
                Files.copy(file, target.resolve(source.relativize(file)), StandardCopyOption.REPLACE_EXISTING);
            }
            return FileVisitResult.CONTINUE;
        }
    }); }
    private void deleteWorldFolder(String worldName) {
        File legacyFolder = new File(Bukkit.getWorldContainer(), worldName);
        if (legacyFolder.exists()) {
            deleteDirectoryRecursive(legacyFolder);
        }
        
        if (!Bukkit.getWorlds().isEmpty()) {
            String mainWorldName = Bukkit.getWorlds().getFirst().getName();
            File migratedFolder = new File(Bukkit.getWorldContainer(), mainWorldName + "/dimensions/minecraft/" + worldName);
            if (migratedFolder.exists()) {
                deleteDirectoryRecursive(migratedFolder);
            }
        }
    }
    private void deleteDirectoryRecursive(File file) {
        if (file.exists()) {
            File[] files = file.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isDirectory()) {
                        deleteDirectoryRecursive(f);
                    } else {
                        if (!f.delete()) {
                            getLogger().warning("Failed to delete file: " + f.getAbsolutePath());
                        }
                    }
                }
            }
            if (!file.delete()) {
                getLogger().warning("Failed to delete directory: " + file.getAbsolutePath());
            }
        }
    }

    private void clearDirectoryContents(File dir) {
        if (dir.exists() && dir.isDirectory()) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isDirectory()) {
                        deleteDirectoryRecursive(f);
                    } else {
                        if (!f.delete()) {
                            getLogger().warning("Failed to delete file: " + f.getAbsolutePath());
                        }
                    }
                }
            }
        }
    }

    private void copyWorldSubfolderToBackup(File source, File target) {
        if (source.exists()) {
            try {
                copyDirectory(source.toPath(), target.toPath());
            } catch (IOException e) {
                getLogger().warning("Failed to backup folder " + source.getName() + ": " + e.getMessage());
            }
        }
    }

    private void resetAllPlayerDataAndProgress() {
        String mainWorldName = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
        File mainWorldDir = new File(Bukkit.getWorldContainer(), mainWorldName);

        // Clear files on disk (for offline players)
        clearDirectoryContents(getPlayerDataFolder(mainWorldDir));
        clearDirectoryContents(getStatsFolder(mainWorldDir));
        clearDirectoryContents(getAdvancementsFolder(mainWorldDir));
        clearDirectoryContents(new File(mainWorldDir, "data"));

        clearAllLimboSavedStates();
        currentRunParticipants.clear();
        isLimboAllActive = false;

        // Reset global scoreboard in RAM (only if enabled in config)
        if (clearScoreboardOnReset) {
            try {
                org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
                for (org.bukkit.scoreboard.Objective obj : new HashSet<>(sb.getObjectives())) {
                    if (obj.getName().startsWith("wr_")) {
                        obj.unregister();
                    }
                }
            } catch (Exception e) {
                getLogger().warning("Failed to reset scoreboard objectives: " + e.getMessage());
            }
        }

        // Reset online players in-memory progress
        for (Player p : Bukkit.getOnlinePlayers()) {
            resetPlayerProgressInMemory(p);
        }
    }

    private boolean isVersion26OrNewer() {
        try {
            String versionStr = Bukkit.getBukkitVersion();
            String mcVersion = versionStr.split("-")[0];
            String[] parts = mcVersion.split("\\.");
            int major = Integer.parseInt(parts[0]);
            return major >= 26;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean useNewPlayerFolderLayout(File mainWorldDir) {
        if (new File(mainWorldDir, "players/data").exists()) {
            return true;
        }
        return isVersion26OrNewer();
    }

    private File getPlayerDataFolder(File mainWorldDir) {
        if (useNewPlayerFolderLayout(mainWorldDir)) {
            return new File(mainWorldDir, "players/data");
        }
        return new File(mainWorldDir, "playerdata");
    }

    private File getStatsFolder(File mainWorldDir) {
        if (useNewPlayerFolderLayout(mainWorldDir)) {
            return new File(mainWorldDir, "players/stats");
        }
        return new File(mainWorldDir, "stats");
    }

    private File getAdvancementsFolder(File mainWorldDir) {
        if (useNewPlayerFolderLayout(mainWorldDir)) {
            return new File(mainWorldDir, "players/advancements");
        }
        return new File(mainWorldDir, "advancements");
    }

    private void applyPlayerStatsFromBackup(Player p, File backupStatsDir) {
        File statsFile = new File(backupStatsDir, p.getUniqueId().toString() + ".json");
        if (!statsFile.exists()) return;

        try (java.io.FileReader reader = new java.io.FileReader(statsFile)) {
            JsonObject root = new Gson().fromJson(reader, JsonObject.class);
            if (root == null || !root.has("stats")) return;
            JsonObject statsObj = root.getAsJsonObject("stats");

            for (Map.Entry<String, JsonElement> categoryEntry : statsObj.entrySet()) {
                String category = categoryEntry.getKey(); // e.g. "minecraft:custom"
                if (!categoryEntry.getValue().isJsonObject()) continue;
                JsonObject categoryObj = categoryEntry.getValue().getAsJsonObject();

                for (Map.Entry<String, JsonElement> statEntry : categoryObj.entrySet()) {
                    String statKey = statEntry.getKey(); // e.g. "minecraft:jump"
                    int value = statEntry.getValue().getAsInt();

                    // Strip "minecraft:" prefix
                    String keyName = statKey.contains(":") ? statKey.split(":")[1] : statKey;

                    try {
                        switch (category) {
                            case "minecraft:custom" -> {
                                try {
                                    Statistic stat = Statistic.valueOf(keyName.toUpperCase());
                                    p.setStatistic(stat, value);
                                } catch (IllegalArgumentException ignored) {}
                            }
                            case "minecraft:mined" -> {
                                Material mat = Material.matchMaterial(keyName.toUpperCase());
                                if (mat != null) p.setStatistic(Statistic.MINE_BLOCK, mat, value);
                            }
                            case "minecraft:crafted" -> {
                                Material mat = Material.matchMaterial(keyName.toUpperCase());
                                if (mat != null) p.setStatistic(Statistic.CRAFT_ITEM, mat, value);
                            }
                            case "minecraft:used" -> {
                                Material mat = Material.matchMaterial(keyName.toUpperCase());
                                if (mat != null) p.setStatistic(Statistic.USE_ITEM, mat, value);
                            }
                            case "minecraft:broken" -> {
                                Material mat = Material.matchMaterial(keyName.toUpperCase());
                                if (mat != null) p.setStatistic(Statistic.BREAK_ITEM, mat, value);
                            }
                            case "minecraft:picked_up" -> {
                                Material mat = Material.matchMaterial(keyName.toUpperCase());
                                if (mat != null) p.setStatistic(Statistic.PICKUP, mat, value);
                            }
                            case "minecraft:dropped" -> {
                                Material mat = Material.matchMaterial(keyName.toUpperCase());
                                if (mat != null) p.setStatistic(Statistic.DROP, mat, value);
                            }
                            case "minecraft:killed" -> {
                                try {
                                    EntityType entity = EntityType.valueOf(keyName.toUpperCase());
                                    p.setStatistic(Statistic.KILL_ENTITY, entity, value);
                                } catch (IllegalArgumentException ignored) {}
                            }
                            case "minecraft:killed_by" -> {
                                try {
                                    EntityType entity = EntityType.valueOf(keyName.toUpperCase());
                                    p.setStatistic(Statistic.ENTITY_KILLED_BY, entity, value);
                                } catch (IllegalArgumentException ignored) {}
                            }
                        }
                    } catch (Exception e) {
                        // Suppress specific errors during loading
                    }
                }
            }
        } catch (Exception e) {
            getLogger().warning("Failed to apply stats from backup for " + p.getName() + ": " + e.getMessage());
        }
    }

    private void applyPlayerAdvancementsFromBackup(Player p, File backupAdvDir) {
        File advFile = new File(backupAdvDir, p.getUniqueId().toString() + ".json");
        if (!advFile.exists()) return;

        try (java.io.FileReader reader = new java.io.FileReader(advFile)) {
            JsonObject root = new Gson().fromJson(reader, JsonObject.class);
            if (root == null) return;

            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                String advKeyStr = entry.getKey(); // e.g. "minecraft:story/mine_stone"
                if (advKeyStr.equals("DataVersion")) continue;
                if (!entry.getValue().isJsonObject()) continue;
                JsonObject advObj = entry.getValue().getAsJsonObject();

                if (!advObj.has("criteria")) continue;
                JsonObject criteriaObj = advObj.getAsJsonObject("criteria");

                NamespacedKey nsKey = NamespacedKey.fromString(advKeyStr);
                if (nsKey == null) continue;

                Advancement adv = Bukkit.getAdvancement(nsKey);
                if (adv == null) continue;

                AdvancementProgress progress = p.getAdvancementProgress(adv);

                // Revoke current progress to start clean
                for (String awarded : new ArrayList<>(progress.getAwardedCriteria())) {
                    progress.revokeCriteria(awarded);
                }

                // Grant criteria from JSON
                for (Map.Entry<String, JsonElement> critEntry : criteriaObj.entrySet()) {
                    String criterion = critEntry.getKey();
                    progress.awardCriteria(criterion);
                }
            }
        } catch (Exception e) {
            getLogger().warning("Failed to apply advancements from backup for " + p.getName() + ": " + e.getMessage());
        }
    }

    private void resetPlayerProgressInMemory(Player p) {
        // 1. Reset advancements (achievements)
        try {
            Iterator<Advancement> it = Bukkit.advancementIterator();
            while (it.hasNext()) {
                Advancement adv = it.next();
                AdvancementProgress progress = p.getAdvancementProgress(adv);
                for (String criterion : progress.getAwardedCriteria()) {
                    progress.revokeCriteria(criterion);
                }
            }
        } catch (Exception e) {
            getLogger().warning("Failed to reset achievements for " + p.getName() + ": " + e.getMessage());
        }

        // 2. Reset stats
        try {
            for (Statistic statistic : Statistic.values()) {
                if (statistic.getType() == Statistic.Type.UNTYPED) {
                    try {
                        p.setStatistic(statistic, 0);
                    } catch (IllegalArgumentException ignored) {}
                } else if (statistic.getType() == Statistic.Type.ENTITY) {
                    for (EntityType type : EntityType.values()) {
                        try {
                            p.setStatistic(statistic, type, 0);
                        } catch (IllegalArgumentException ignored) {}
                    }
                } else {
                    for (Material mat : Material.values()) {
                        try {
                            p.setStatistic(statistic, mat, 0);
                        } catch (IllegalArgumentException ignored) {}
                    }
                }
            }
        } catch (Exception e) {
            getLogger().warning("Failed to reset statistics for " + p.getName() + ": " + e.getMessage());
        }

        // 3. Clear Ender Chest
        try {
            p.getEnderChest().clear();
        } catch (Exception e) {
            getLogger().warning("Failed to clear Ender Chest for " + p.getName() + ": " + e.getMessage());
        }
    }
    private void manageBackupLimit(File backupsDir) { String limitStr = getConfig().getString("backup.limit", "all"); if(limitStr.equalsIgnoreCase("all")) return; try { int limit = Integer.parseInt(limitStr); File[] backups = backupsDir.listFiles(File::isDirectory); if (backups != null && backups.length > limit) { Arrays.sort(backups, Comparator.comparingLong(File::lastModified)); int toDelete = backups.length - limit; for(int i=0; i<toDelete; i++) deleteDirectoryRecursive(backups[i]); } } catch(Exception ignored) {} }

    private void createTemplateFolders() {
        try {
            File templatesDir = getTemplateFolder();
            if (!templatesDir.exists()) {
                templatesDir.mkdirs();
            }

            File readme = new File(templatesDir, "README.txt");
            if (!readme.exists()) {
                try (java.io.FileWriter writer = new java.io.FileWriter(readme)) {
                    writer.write("=== WorldReset Templates Instruction / Instrukcja Szablonów ===\n\n");
                    writer.write("[EN] How to use:\n");
                    writer.write("1. Set 'template.enabled: true' in config.yml.\n");
                    writer.write("2. Drop your world folder(s) directly into this templates directory.\n");
                    writer.write("   - Singleplayer save: Drop one folder (e.g. 'my_world' containing 'level.dat', 'region', 'DIM-1', 'DIM1'). The plugin automatically extracts Nether and End.\n");
                    writer.write("   - Multiplayer layout: Drop separate folders for dimensions. Any folder containing 'nether' in its name becomes Nether, 'end' becomes End, and any other folder becomes Overworld.\n");
                    writer.write("3. During reset, the plugin will load these maps instead of generating them from seed.\n\n");
                    writer.write("[PL] Jak używać:\n");
                    writer.write("1. Ustaw 'template.enabled: true' w pliku config.yml.\n");
                    writer.write("2. Wrzuć folder(y) swojego świata bezpośrednio do tego katalogu szablonów.\n");
                    writer.write("   - Świat z Singleplayer: Wrzuć jeden folder (np. 'moj_swiat' zawierający 'level.dat', 'region', 'DIM-1', 'DIM1'). Plugin automatycznie wyodrębni Nether i End.\n");
                    writer.write("   - Świat z Multiplayer: Wrzuć osobne foldery dla wymiarów. Folder z 'nether' w nazwie staje się Netherem, z 'end' Endem, a każdy inny Overworldem.\n");
                    writer.write("3. Podczas resetu, plugin skopiuje te mapy zamiast generować je na nowo z seeda.\n");
                }
            }
        } catch (Exception e) {
            getLogger().warning("Failed to create template folders: " + e.getMessage());
        }
    }

    private void copyTemplateFolder(File source, File target) throws IOException {
        if (!source.exists()) return;
        copyDirectory(source.toPath(), target.toPath());
        File uidFile = new File(target, "uid.dat");
        if (uidFile.exists()) {
            uidFile.delete();
        }
    }

    private void createDatapacksFolder() {
        try {
            File datapacksDir = getDatapacksFolder();
            if (!datapacksDir.exists()) {
                datapacksDir.mkdirs();
            }

            File readme = new File(datapacksDir, "README.txt");
            if (!readme.exists()) {
                try (java.io.FileWriter writer = new java.io.FileWriter(readme)) {
                    writer.write("=== WorldReset Datapacks Instruction ===\n\n");
                    writer.write("1. Set 'datapacks.enabled: true' in config.yml (or use '/wr datapacks enable').\n");
                    writer.write("2. Drop your datapack files (.zip) or uncompressed folders (containing 'pack.mcmeta') into this directory.\n");
                    writer.write("3. During every world reset or new generation, all datapacks from this folder will be automatically injected into the new world's /datapacks folder before it loads.\n");
                }
            }
        } catch (Exception e) {
            getLogger().warning("Failed to create datapacks folder: " + e.getMessage());
        }
    }

    private List<File> getAvailableDatapacks() {
        File folder = getDatapacksFolder();
        List<File> result = new ArrayList<>();
        if (!folder.exists() || !folder.isDirectory()) return result;

        File[] files = folder.listFiles();
        if (files == null) return result;

        for (File f : files) {
            if (f.getName().equalsIgnoreCase("README.txt")) continue;
            if (f.isFile() && f.getName().toLowerCase().endsWith(".zip")) {
                result.add(f);
            } else if (f.isDirectory() && new File(f, "pack.mcmeta").exists()) {
                result.add(f);
            }
        }
        return result;
    }

    private File getPrimaryWorldDatapacksFolder() {
        String mainWorldName = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
        return new File(Bukkit.getWorldContainer(), mainWorldName + File.separator + "datapacks");
    }

    private File getInjectedHistoryFile() {
        return new File(getDataFolder(), ".injected_datapacks.txt");
    }

    private Set<String> getInjectedDatapacksHistory() {
        Set<String> set = new HashSet<>();
        File file = getInjectedHistoryFile();
        if (!file.exists()) return set;
        try {
            for (String line : Files.readAllLines(file.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) set.add(trimmed);
            }
        } catch (IOException e) {
            getLogger().warning("Could not read injected datapacks history: " + e.getMessage());
        }
        return set;
    }

    private void saveInjectedDatapacksHistory(Set<String> injectedNames) {
        File file = getInjectedHistoryFile();
        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            Files.write(file.toPath(), injectedNames, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            getLogger().warning("Could not save injected datapacks history: " + e.getMessage());
        }
    }

    private boolean copyDatapackEntry(File source, File destination) throws IOException {
        if (source.isDirectory()) {
            if (destination.exists()) {
                deleteDirectoryRecursive(destination);
            }
            copyDirectory(source.toPath(), destination.toPath());
            return true;
        } else {
            if (destination.exists() && destination.isFile()
                    && destination.length() == source.length()
                    && destination.lastModified() == source.lastModified()) {
                return false;
            }
            Files.copy(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
            destination.setLastModified(source.lastModified());
            return true;
        }
    }

    private void deleteSafely(File target) {
        if (!target.exists()) return;
        deleteDirectoryRecursive(target);
        if (target.exists()) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (target.exists()) deleteDirectoryRecursive(target);
            }, 10L);
        }
    }

    private void refreshPaperDatapacks() {
        try {
            Object mgr = Bukkit.class.getMethod("getDatapackManager").invoke(null);
            if (mgr != null) {
                mgr.getClass().getMethod("refreshPacks").invoke(mgr);
            }
        } catch (NoSuchMethodException ignored) {
            // Non-Paper server without DatapackManager API
        } catch (Throwable e) {
            getLogger().warning("Failed to refresh Paper datapack manager: " + e.getMessage());
        }
    }

    private Boolean isDatapackEnabledInEngine(String packFileName) {
        String packId = "file/" + packFileName;
        try {
            Object mgr = Bukkit.class.getMethod("getDatapackManager").invoke(null);
            if (mgr != null) {
                Collection<?> packs = (Collection<?>) mgr.getClass().getMethod("getPacks").invoke(mgr);
                for (Object pack : packs) {
                    String name = (String) pack.getClass().getMethod("getName").invoke(pack);
                    if (packId.equals(name)) {
                        return (Boolean) pack.getClass().getMethod("isEnabled").invoke(pack);
                    }
                }
                return false;
            }
        } catch (NoSuchMethodException ignored) {
            return null;
        } catch (Throwable e) {
            getLogger().warning("Failed to check datapack state for '" + packId + "': " + e.getMessage());
        }
        return null;
    }

    private boolean setDatapackEnabledInEngine(String packFileName, boolean enabled) {
        String packId = "file/" + packFileName;
        try {
            Object mgr = Bukkit.class.getMethod("getDatapackManager").invoke(null);
            if (mgr != null) {
                Collection<?> packs = (Collection<?>) mgr.getClass().getMethod("getPacks").invoke(mgr);
                for (Object pack : packs) {
                    String name = (String) pack.getClass().getMethod("getName").invoke(pack);
                    if (packId.equals(name)) {
                        boolean currentlyEnabled = (Boolean) pack.getClass().getMethod("isEnabled").invoke(pack);
                        if (currentlyEnabled == enabled) {
                            return false;
                        }
                        pack.getClass().getMethod("setEnabled", boolean.class).invoke(pack, enabled);
                        return true;
                    }
                }
            }
        } catch (NoSuchMethodException ignored) {
            // Fall back to console command on non-Paper servers
        } catch (Throwable e) {
            getLogger().warning("DatapackManager failed for '" + packId + "' (enabled=" + enabled + "): " + e.getMessage());
        }
        try {
            boolean dispatched = Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                    "datapack " + (enabled ? "enable" : "disable") + " \"" + packId + "\"");
            if (!dispatched) {
                getLogger().warning("Failed to dispatch datapack command for '" + packId + "'.");
            }
            return dispatched;
        } catch (Exception e) {
            getLogger().warning("Error dispatching datapack command for '" + packId + "': " + e.getMessage());
            return false;
        }
    }

    private int injectDatapacksToWorld(String targetWorldName) {
        File primaryDatapacks = getPrimaryWorldDatapacksFolder();
        String mainWorldName = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
        boolean isEnabled = getConfig().getBoolean("datapacks.enabled", false);
        Set<String> previousInjected = getInjectedDatapacksHistory();
        List<File> datapacks = isEnabled ? getAvailableDatapacks() : Collections.emptyList();

        if (!isEnabled || datapacks.isEmpty()) {
            if (isEnabled && datapacks.isEmpty()) {
                getLogger().warning("Datapack injection is enabled, but no valid datapacks (.zip or folder with pack.mcmeta) were found in: "
                        + getDatapacksFolder().getAbsolutePath());
            }
            if (!previousInjected.isEmpty()) {
                boolean cleanupChanged = false;
                for (String oldPack : previousInjected) {
                    if (setDatapackEnabledInEngine(oldPack, false)) {
                        cleanupChanged = true;
                    }
                }
                if (cleanupChanged) {
                    try {
                        Bukkit.reloadData();
                    } catch (Exception e) {
                        getLogger().warning("Failed to reload datapacks during cleanup: " + e.getMessage());
                    }
                }
                for (String oldPack : previousInjected) {
                    deleteSafely(new File(primaryDatapacks, oldPack));
                }
                saveInjectedDatapacksHistory(Collections.emptySet());
                getLogger().info("Cleaned up previously injected datapack(s) from " + mainWorldName + "/datapacks.");
            }
            return 0;
        }

        if (!primaryDatapacks.exists() && !primaryDatapacks.mkdirs()) {
            getLogger().warning("Could not create datapacks directory: " + primaryDatapacks.getAbsolutePath());
            return 0;
        }

        Set<String> currentNames = new HashSet<>();
        for (File dp : datapacks) currentNames.add(dp.getName());

        boolean changed = false;

        List<String> removedPacks = new ArrayList<>();
        for (String oldPack : previousInjected) {
            if (!currentNames.contains(oldPack)) {
                removedPacks.add(oldPack);
            }
        }
        if (!removedPacks.isEmpty()) {
            for (String oldPack : removedPacks) {
                setDatapackEnabledInEngine(oldPack, false);
                changed = true;
            }
            try {
                Bukkit.reloadData();
            } catch (Exception e) {
                getLogger().warning("Failed to reload datapacks after removing old pack(s): " + e.getMessage());
            }
            for (String oldPack : removedPacks) {
                deleteSafely(new File(primaryDatapacks, oldPack));
            }
        }

        int copiedCount = 0;
        int validCount = 0;
        for (File dp : datapacks) {
            try {
                boolean wasCopied = copyDatapackEntry(dp, new File(primaryDatapacks, dp.getName()));
                validCount++;
                if (wasCopied) {
                    copiedCount++;
                    changed = true;
                }
            } catch (IOException e) {
                getLogger().warning("Failed to inject datapack " + dp.getName() + " into " + primaryDatapacks.getAbsolutePath() + ": " + e.getMessage());
            }
        }

        saveInjectedDatapacksHistory(currentNames);

        boolean needsEnable = false;
        for (String name : currentNames) {
            Boolean enabledState = isDatapackEnabledInEngine(name);
            if (enabledState == null || !enabledState) {
                needsEnable = true;
                break;
            }
        }

        if (copiedCount > 0 || needsEnable) {
            refreshPaperDatapacks();
            for (String name : currentNames) {
                if (setDatapackEnabledInEngine(name, true)) {
                    changed = true;
                }
            }
        }

        if (changed) {
            try {
                Bukkit.reloadData();
            } catch (Exception e) {
                getLogger().warning("Failed to reload datapacks: " + e.getMessage());
            }
            getLogger().info("Successfully injected " + validCount + " datapack(s) into " + mainWorldName
                    + "/datapacks. (Note: worldgen/biome/structure datapacks require a full server restart to take effect.)");
        } else {
            getLogger().info("Datapacks in " + mainWorldName + "/datapacks are already up to date and enabled ("
                    + validCount + " pack(s)).");
        }
        return validCount;
    }

    private void initDynamicNames() {
        STRUCTURE_NAMES.clear();
        STRUCTURE_NAMES.addAll(Arrays.asList("VILLAGE", "MINESHAFT", "RUINED_PORTAL", "SHIPWRECK", "ABANDONED_CAMP"));

        try {
            Registry<Structure> structRegistry = io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.STRUCTURE);
            java.util.Set<String> nonOverworld = java.util.Set.of("FORTRESS", "NETHER_FOSSIL", "BASTION_REMNANT", "END_CITY");
            for (Structure s : structRegistry) {
                String name = s.key().value().toUpperCase();
                if (nonOverworld.contains(name) || name.contains("_NETHER")) continue;
                if (!STRUCTURE_NAMES.contains(name)) {
                    STRUCTURE_NAMES.add(name);
                }
            }
        } catch (Throwable e) {
            STRUCTURE_NAMES.addAll(Arrays.asList(
                "DESERT_PYRAMID", "JUNGLE_PYRAMID", "PILLAGER_OUTPOST", "MANSION",
                "ANCIENT_CITY", "STRONGHOLD", "MONUMENT", "BURIED_TREASURE", "IGLOO",
                "SWAMP_HUT", "TRAIL_RUINS", "TRIAL_CHAMBERS", "OCEAN_RUIN", "OCEAN_RUIN_WARM",
                "ABANDONED_CAMP"
            ));
        }

        BIOME_NAMES.clear();
        try {
            Registry<Biome> biomeRegistry = io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.BIOME);
            for (Biome b : biomeRegistry) {
                String name = b.key().value().toUpperCase();
                if (!BIOME_NAMES.contains(name)) {
                    BIOME_NAMES.add(name);
                }
            }
        } catch (Throwable e) {
            BIOME_NAMES.addAll(Arrays.asList(
                "PLAINS", "SUNFLOWER_PLAINS", "DESERT", "FOREST", "FLOWER_FOREST", "BIRCH_FOREST",
                "OLD_GROWTH_BIRCH_FOREST", "DARK_FOREST", "TAIGA", "OLD_GROWTH_PINE_TAIGA",
                "OLD_GROWTH_SPRUCE_TAIGA", "SNOWY_TAIGA", "SWAMP", "MANGROVE_SWAMP",
                "JUNGLE", "SPARSE_JUNGLE", "BAMBOO_JUNGLE", "BADLANDS", "WOODED_BADLANDS",
                "ERODED_BADLANDS", "SAVANNA", "SAVANNA_PLATEAU", "WINDSWEPT_SAVANNA",
                "WINDSWEPT_HILLS", "WINDSWEPT_GRAVELLY_HILLS", "WINDSWEPT_FOREST",
                "SNOWY_PLAINS", "ICE_SPIKES", "SNOWY_SLOPES", "FROZEN_PEAKS", "JAGGED_PEAKS",
                "STONY_PEAKS", "MUSHROOM_FIELDS", "CHERRY_GROVE", "PALE_GARDEN", "DAPPLED_FOREST",
                "MEADOW", "GROVE", "STONY_SHORE", "RIVER", "FROZEN_RIVER",
                "BEACH", "SNOWY_BEACH", "WARM_OCEAN", "LUKEWARM_OCEAN", "DEEP_LUKEWARM_OCEAN",
                "OCEAN", "DEEP_OCEAN", "COLD_OCEAN", "DEEP_COLD_OCEAN", "FROZEN_OCEAN",
                "DEEP_FROZEN_OCEAN", "DRIPSTONE_CAVES", "LUSH_CAVES", "DEEP_DARK"
            ));
        }

        Collections.sort(STRUCTURE_NAMES);
        Collections.sort(BIOME_NAMES);
    }

    // --- LOGIKA TIMERA ---

    private void resetTimerData() {
        globalElapsedTime = 0;
        globalElapsedTicks = 0;
        playerStartTimes.clear();
        playerElapsedTimes.clear();
        playerElapsedTicks.clear();
        playersFinished.clear();
    }

    private void startTimer() {
        if (!timerEnabled) return;
        if (timerRunning) return;

        if (goalReachedPause) {
            resetTimerData();
            goalReachedPause = false;
        }

        timerRunning = true;
        long now = System.currentTimeMillis();

        if (timerScope.equals("GLOBAL")) {
            globalStartTime = now - globalElapsedTime;
        } else {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!playersFinished.contains(p.getUniqueId())) {
                    long elapsed = playerElapsedTimes.getOrDefault(p.getUniqueId(), 0L);
                    playerStartTimes.put(p.getUniqueId(), now - elapsed);
                }
            }
        }

        startTimerTask();
        announceTimerStart();
        syncAllScoreboards();
    }

    private void stopTimer() {
        stopTimer(false);
    }

    private void stopTimer(boolean silent) {
        if (!timerEnabled) return;
        if (timerRunning) {
            timerRunning = false;
            goalReachedPause = false;
            if (timerTask != null) {
                timerTask.cancel();
                timerTask = null;
            }
            if (!silent) {
                broadcastKey("timer-paused");
            }
            syncAllScoreboards();
        }
    }

    private void resetAndStartTimer() {
        if (!timerEnabled) return;

        if (timerTask != null) {
            timerTask.cancel();
            timerTask = null;
        }

        resetTimerData();
        goalReachedPause = false;

        long now = System.currentTimeMillis();
        if (timerScope.equals("GLOBAL")) {
            globalStartTime = now;
        } else {
            for (Player p : Bukkit.getOnlinePlayers()) {
                playerStartTimes.put(p.getUniqueId(), now);
            }
        }

        if (!timerRunning) {
            timerRunning = true;
            announceTimerStart();
        }
        startTimerTask();
        syncAllScoreboards();
    }

    private void announceTimerStart() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean isSilent = isPlayerSilent(p);

            String goalDesc = formatGoalDescription(p);
            String title = getMsgRaw(p, "timer-title-started");
            String subtitle = !goalDesc.isEmpty() ? "§e" + goalDesc : "";
            sendTitleToPlayer(p, title, subtitle, 10, 60, 20);

            if (!isSilent) {
                p.sendMessage(getMsg(p, "timer-started"));
                if (!goalDesc.isEmpty()) {
                    p.sendMessage(getMsg(p, "timer-goal-chat").replace("{goal}", goalDesc));
                }
            }
        }
        Bukkit.getConsoleSender().sendMessage(getMsg("timer-started"));
        String consoleGoal = formatGoalDescription(Bukkit.getConsoleSender());
        if (!consoleGoal.isEmpty()) {
            Bukkit.getConsoleSender().sendMessage(getMsg("timer-goal-chat").replace("{goal}", consoleGoal));
        }
    }

    private String formatGoalDescription(CommandSender receiver) {
        if (!timerEnabled || timerGoalType == null || timerGoalType.equals("NONE") || timerGoalValue == null || timerGoalValue.isEmpty()) {
            return "";
        }

        switch (timerGoalType) {
            case "PORTAL" -> {
                String portalKey = "goal-portal-" + timerGoalValue.toLowerCase();
                String res = getMsgRaw(receiver, portalKey);
                if (res == null || res.equals(portalKey) || res.startsWith("goal-portal-")) {
                    return "Portal: " + formatFriendlyTargetName(timerGoalValue);
                }
                return res;
            }
            case "ENTITY" -> {
                String name = formatFriendlyTargetName(timerGoalValue);
                return getMsgRaw(receiver, "goal-entity").replace("{target}", name);
            }
            case "ADVANCEMENT" -> {
                String name = formatFriendlyTargetName(timerGoalValue);
                return getMsgRaw(receiver, "goal-advancement").replace("{target}", name);
            }
            case "BLOCK" -> {
                String name = formatFriendlyTargetName(timerGoalValue);
                return getMsgRaw(receiver, "goal-block").replace("{target}", name);
            }
            case "ITEM" -> {
                String name = formatFriendlyTargetName(timerGoalValue);
                return getMsgRaw(receiver, "goal-item").replace("{target}", name);
            }
            default -> {
                return formatFriendlyTargetName(timerGoalValue);
            }
        }
    }

    private String formatFriendlyTargetName(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = raw;
        if (s.contains(":")) s = s.substring(s.indexOf(":") + 1);
        if (s.contains("/")) s = s.substring(s.lastIndexOf("/") + 1);
        String[] words = s.replace("_", " ").toLowerCase().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" ");
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    private void startTimerTask() {
        if (timerTask != null) timerTask.cancel();

        timerTask = new BukkitRunnable() {
            private int tickCount = 0;

            @Override
            public void run() {
                if (!timerRunning) {
                    this.cancel();
                    return;
                }

                // Check ITEM goal and update live run scoreboard once every 10 ticks (0.5s)
                tickCount++;
                if (tickCount >= 10) {
                    tickCount = 0;
                    
                    try {
                        org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
                        org.bukkit.scoreboard.Objective runMsObj = getOrRegisterObjective(sb, "wr_run_ms", "Run (Millis)");
                        org.bukkit.scoreboard.Objective runSecObj = getOrRegisterObjective(sb, "wr_run_sec", "Run (Seconds)");
                        org.bukkit.scoreboard.Objective runMinObj = getOrRegisterObjective(sb, "wr_run_min", "Run (Minutes)");
                        org.bukkit.scoreboard.Objective runTicksObj = getOrRegisterObjective(sb, "wr_run_ticks", "Run (Ticks)");

                        org.bukkit.scoreboard.Objective playersActiveObj = sb.getObjective("wr_players_active");
                        org.bukkit.scoreboard.Objective timerStatusObj = sb.getObjective("wr_timer_status");
                        org.bukkit.scoreboard.Objective playerFinishedObj = sb.getObjective("wr_player_finished");

                        World w = Bukkit.getWorld(gameWorldName);
                        int activePlayers = w != null ? w.getPlayers().size() : 0;
                        int timerStatusVal = goalReachedPause ? 2 : (timerRunning ? 1 : 0);

                        for (Player p : Bukkit.getOnlinePlayers()) {
                            if (!p.getWorld().getName().equals(limboWorldName)) {
                                long elapsed = getRawLiveTime(p.getUniqueId());
                                runMsObj.getScore(p.getName()).setScore((int) elapsed);
                                runSecObj.getScore(p.getName()).setScore((int) (elapsed / 1000L));
                                runMinObj.getScore(p.getName()).setScore((int) (elapsed / 60000L));
                                runTicksObj.getScore(p.getName()).setScore((int) (elapsed / 50L));

                                if (playersActiveObj != null) {
                                    playersActiveObj.getScore(p.getName()).setScore(activePlayers);
                                }
                                if (timerStatusObj != null) {
                                    timerStatusObj.getScore(p.getName()).setScore(timerStatusVal);
                                }
                                if (playerFinishedObj != null) {
                                    int playerFinishedVal = playersFinished.contains(p.getUniqueId()) ? 1 : 0;
                                    playerFinishedObj.getScore(p.getName()).setScore(playerFinishedVal);
                                }
                            }
                        }
                    } catch (Exception ignored) {}

                    if (timerGoalType.equals("ITEM")) {
                        for (Player p : Bukkit.getOnlinePlayers()) {
                            if (!p.getWorld().getName().equals(limboWorldName)) {
                                for (org.bukkit.inventory.ItemStack item : p.getInventory().getContents()) {
                                    if (item != null) {
                                        String itemKey = item.getType().key().asString().toLowerCase(); // e.g. "minecraft:diamond"
                                        checkTimerGoal(p, "ITEM", itemKey);
                                    }
                                }
                            }
                        }
                    }
                }

                if (timerScope.equals("GLOBAL")) {
                    if (timerMode.equals("IGT")) {
                        globalElapsedTicks++;
                        updateActionBarGlobal(formatTime(globalElapsedTicks * 50L, false));
                    } else {
                        globalElapsedTime = System.currentTimeMillis() - globalStartTime;
                        updateActionBarGlobal(formatTime(globalElapsedTime, false));
                    }
                } else {
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        if (playersFinished.contains(p.getUniqueId())) {
                            long finalTime = playerElapsedTimes.getOrDefault(p.getUniqueId(), 0L);
                            if (timerMode.equals("IGT")) finalTime = playerElapsedTicks.getOrDefault(p.getUniqueId(), 0) * 50L;
                            sendActionBar(p, getMsg(p, "timer-finished-action").replace("{time}", formatTime(finalTime, true)));
                        } else {
                            if (timerMode.equals("IGT")) {
                                int ticks = playerElapsedTicks.getOrDefault(p.getUniqueId(), 0) + 1;
                                playerElapsedTicks.put(p.getUniqueId(), ticks);
                                sendActionBar(p, formatTime(ticks * 50L, false));
                            } else {
                                if (!playerStartTimes.containsKey(p.getUniqueId())) {
                                    playerStartTimes.put(p.getUniqueId(), System.currentTimeMillis());
                                }
                                long start = playerStartTimes.get(p.getUniqueId());
                                long elapsed = System.currentTimeMillis() - start;
                                playerElapsedTimes.put(p.getUniqueId(), elapsed);
                                sendActionBar(p, formatTime(elapsed, false));
                            }
                        }
                    }
                }
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void checkTimerGoal(Player p, String triggerType, String triggerValue) {
        if (!timerEnabled || !timerRunning) return;
        if (timerGoalType.equals("NONE")) return;

        if (timerGoalType.equals(triggerType)) {
            boolean isMatch = false;
            if (triggerType.equals("PORTAL")) {
                if (timerGoalValue.equals("ANY") || timerGoalValue.equals(triggerValue)) isMatch = true;
            } else {
                String goal = timerGoalValue.toLowerCase();
                String trigger = triggerValue.toLowerCase();
                if (goal.equals(trigger)) {
                    isMatch = true;
                } else if (goal.contains(":") && !trigger.contains(":")) {
                    if (goal.endsWith(":" + trigger)) isMatch = true;
                } else if (!goal.contains(":") && trigger.contains(":")) {
                    if (trigger.endsWith(":" + goal)) isMatch = true;
                }
            }

            if (isMatch) handleTimerWin(p);
        }
    }

    private void handleTimerWin(Player winner) {
        long finalTime = 0;
        if (timerScope.equals("GLOBAL")) {
            timerRunning = false;
            goalReachedPause = true;

            if (timerTask != null) {
                timerTask.cancel();
                timerTask = null;
            }
            finalTime = timerMode.equals("IGT") ? globalElapsedTicks * 50L : globalElapsedTime;
            String timeStr = formatTime(finalTime, true);
            Map<String, String> winRep = new HashMap<>();
            winRep.put("{player}", winner.getName());
            winRep.put("{time}", timeStr);
            broadcastKey("timer-win-global", winRep);
            for (Player p : Bukkit.getOnlinePlayers()) {
                sendActionBar(p, getMsg(p, "timer-finished-action").replace("{time}", timeStr));
            }
        } else {
            if (!playersFinished.contains(winner.getUniqueId())) {
                playersFinished.add(winner.getUniqueId());
                finalTime = timerMode.equals("IGT") ? playerElapsedTicks.getOrDefault(winner.getUniqueId(), 0) * 50L : playerElapsedTimes.getOrDefault(winner.getUniqueId(), 0L);
                String timeStr = formatTime(finalTime, true);
                Map<String, String> winRep = new HashMap<>();
                winRep.put("{player}", winner.getName());
                winRep.put("{time}", timeStr);
                broadcastKey("timer-win-individual", winRep);
                sendActionBar(winner, getMsg(winner, "timer-finished-action").replace("{time}", timeStr));
            }
        }

        if (finalTime > 0) {
            try {
                UUID uuid = winner.getUniqueId();
                String path = "players." + uuid.toString();
                
                int completions = recordsConfig.getInt(path + ".completions", 0) + 1;
                recordsConfig.set(path + ".completions", completions);
                recordsConfig.set(path + ".name", winner.getName());
                recordsConfig.set(path + ".last_time", finalTime);

                long currentTotal = recordsConfig.getLong(path + ".total_completion_time", -1);
                if (currentTotal == -1) {
                    long currentPb = recordsConfig.getLong(path + ".pb", -1);
                    if (currentPb > 0 && completions > 1) {
                        currentTotal = currentPb * (completions - 1);
                    } else {
                        currentTotal = 0;
                    }
                }
                recordsConfig.set(path + ".total_completion_time", currentTotal + finalTime);

                long currentPb = recordsConfig.getLong(path + ".pb", -1);
                if (currentPb == -1 || finalTime < currentPb) {
                    recordsConfig.set(path + ".pb", finalTime);
                    String dateStr = new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm:ss").format(new java.util.Date());
                    recordsConfig.set(path + ".pb_date", dateStr);
                    winner.sendMessage(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(getMsg(winner, "timer-new-pb").replace("{time}", formatTime(finalTime, true))));
                }

                World w = Bukkit.getWorld(gameWorldName);
                long seed = w != null ? w.getSeed() : 0;
                updateLeaderboard(winner.getName(), uuid, finalTime, seed);
                saveRecordsFile();
                syncAllScoreboards();
            } catch (Exception e) {
                getLogger().warning("Failed to save player records: " + e.getMessage());
            }
        }
    }

    private String formatTime(long millis, boolean showMs) {
        long hours = millis / 3600000;
        long minutes = (millis % 3600000) / 60000;
        long seconds = (millis % 60000) / 1000;
        long ms = millis % 1000;

        if (showMs) {
            if (hours > 0) return String.format("%d:%02d:%02d.%03d", hours, minutes, seconds, ms);
            return String.format("%d:%02d.%03d", minutes, seconds, ms);
        } else {
            if (hours > 0) return String.format("%d:%02d:%02d", hours, minutes, seconds);
            return String.format("%d:%02d", minutes, seconds);
        }
    }

    private void updateActionBarGlobal(String text) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            sendActionBar(p, text);
        }
    }

    private void sendActionBar(Player p, String text) {
        StringBuilder sb = new StringBuilder();

        // Timer part - only show if timer is enabled and has content
        if (timerEnabled && text != null && !text.isEmpty()) {
            sb.append("&e&l⏱ ").append(text);
        }

        // Damage indicator / notification part (Dual Mode)
        String notif = activeActionBarNotification;
        if (notif != null) {
            if (System.currentTimeMillis() < actionBarNotificationExpiresAt) {
                if (!sb.isEmpty()) {
                    sb.append(" &7| ");
                }
                sb.append(notif);
            } else {
                activeActionBarNotification = null;
            }
        }

        // AutoReset part - hide when at 0 (reset in progress or just finished)
        if (autoResetEnabled && autoResetVisible && autoResetRemainingSeconds > 0) {
            String autoResetText;
            if (autoResetPaused) {
                autoResetText = "&7⟳ " + formatAutoResetTime(autoResetRemainingSeconds) + " &7(||)";
            } else {
                // Color based on remaining time
                String color = autoResetRemainingSeconds <= 30 ? "&c&l" : (autoResetRemainingSeconds <= 120 ? "&6" : "&a");
                autoResetText = color + "⟳ " + formatAutoResetTime(autoResetRemainingSeconds);
            }

            if (!sb.isEmpty()) {
                sb.append(" &7| ");
            }
            sb.append(autoResetText);
        }

        if (sb.isEmpty()) return;

        p.sendActionBar(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(sb.toString()));
    }

    /**
     * Sends the action bar when the timer is NOT running
     * (handles autoreset and temporary damage notifications).
     */
    private void refreshAutoResetActionBar() {
        if (timerEnabled && timerRunning) return; // Timer task already handles display
        boolean hasNotif = activeActionBarNotification != null && System.currentTimeMillis() < actionBarNotificationExpiresAt;
        if (!hasNotif && (!autoResetEnabled || !autoResetVisible)) return;

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().getName().equals(limboWorldName)) {
                sendActionBar(p, "");
            }
        }
    }

    // --- LOGIKA KOMPASU (RADARU) ---
    private void applyLocatorBarGamerule() {
        try {
            org.bukkit.GameRule<?> rule = org.bukkit.GameRule.getByName("locator_bar");
            if (rule != null) {
                for (World w : Bukkit.getWorlds()) {
                    if (w.getName().contains(gameWorldName)) {
                        @SuppressWarnings("unchecked")
                        org.bukkit.GameRule<Boolean> boolRule = (org.bukkit.GameRule<Boolean>) rule;
                        w.setGameRule(boolRule, compassEnabled);
                    }
                }
            }
        } catch (Exception e) {
            getLogger().warning("Could not set locator_bar game rule: " + e.getMessage());
        }
    }

    // --- LOGIKA ZASAD GRY (GAMERULES) ---
    private void captureGameRules() {
        if (!preserveGamerules) return;
        World game = Bukkit.getWorld(gameWorldName);
        if (game == null) return;
        for (String ruleName : game.getGameRules()) {
            try {
                org.bukkit.GameRule<?> rule = org.bukkit.GameRule.getByName(ruleName);
                if (rule != null) {
                    Object val = game.getGameRuleValue(rule);
                    if (val != null) {
                        savedGameRules.put(ruleName, String.valueOf(val));
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private void applySavedGameRules(World world) {
        if (world == null || !preserveGamerules || savedGameRules.isEmpty()) return;
        for (Map.Entry<String, String> entry : savedGameRules.entrySet()) {
            String ruleName = entry.getKey();
            if (ruleName.equalsIgnoreCase("locator_bar")) continue; // Obsługiwane osobno przez compass.enabled
            try {
                org.bukkit.GameRule<?> rule = org.bukkit.GameRule.getByName(ruleName);
                if (rule != null) {
                    if (rule.getType() == Boolean.class) {
                        @SuppressWarnings("unchecked")
                        GameRule<Boolean> boolRule = (GameRule<Boolean>) rule;
                        world.setGameRule(boolRule, Boolean.parseBoolean(entry.getValue()));
                    } else if (rule.getType() == Integer.class) {
                        @SuppressWarnings("unchecked")
                        GameRule<Integer> intRule = (GameRule<Integer>) rule;
                        world.setGameRule(intRule, Integer.parseInt(entry.getValue()));
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    // --- LOGIKA AUTORESETU ---

    private long parseTimeToSeconds(String timeStr) {
        if (timeStr == null || timeStr.isEmpty()) return 3600;
        timeStr = timeStr.trim().toLowerCase();
        try {
            if (timeStr.endsWith("s")) {
                return Long.parseLong(timeStr.substring(0, timeStr.length() - 1));
            } else if (timeStr.endsWith("m")) {
                return Long.parseLong(timeStr.substring(0, timeStr.length() - 1)) * 60;
            } else if (timeStr.endsWith("h")) {
                return Long.parseLong(timeStr.substring(0, timeStr.length() - 1)) * 3600;
            } else {
                return Long.parseLong(timeStr);
            }
        } catch (NumberFormatException e) {
            getLogger().warning("Invalid autoreset time format: " + timeStr + ". Using default 1h.");
            return 3600;
        }
    }

    private void startAutoResetTimer() {
        stopAutoResetTimer();
        if (!autoResetEnabled) return;

        autoResetTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!autoResetEnabled) {
                    this.cancel();
                    return;
                }
                if (autoResetPaused) return;

                autoResetRemainingSeconds--;

                // Last 5 seconds - show title countdown with sound
                if (autoResetRemainingSeconds <= 5 && autoResetRemainingSeconds > 0) {
                    int remaining = (int) autoResetRemainingSeconds;
                    String color = remaining <= 3 ? "§c§l" : "§6§l";
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        if (!p.getWorld().getName().equals(limboWorldName)) {
                            String subtitle = getSubtitle(p, "autoreset-countdown", "World Reset...");
                            sendTitleToPlayer(p, color + remaining, "§7" + subtitle, 0, 25, 5);
                            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, remaining <= 3 ? 1.5f : 1.0f);
                        }
                    }
                }

                if (autoResetRemainingSeconds <= 0) {
                    this.cancel();
                    autoResetTask = null;
                    broadcastKey("autoreset-triggered");
                    startAutoResetReset();

                    // Po resecie restartujemy autoreset jeśli loop
                    if (autoResetLoop) {
                        new BukkitRunnable() {
                            @Override
                            public void run() {
                                autoResetRemainingSeconds = autoResetTotalSeconds;
                                startAutoResetTimer();
                            }
                        }.runTaskLater(Main.this, 100L);
                    }
                }

                // Refresh action bar display for autoreset (when timer is not running)
                refreshAutoResetActionBar();
                syncAutoResetScoreboard();
            }
        }.runTaskTimer(this, 20L, 20L); // Co 1 sekundę (20 ticków)
    }

    private void stopAutoResetTimer() {
        if (autoResetTask != null) {
            autoResetTask.cancel();
            autoResetTask = null;
        }
    }

    private void syncAutoResetScoreboard() {
        try {
            org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
            org.bukkit.scoreboard.Objective arSecObj = getOrRegisterObjective(sb, "wr_autoreset_sec", "AutoReset (Sec)");
            org.bukkit.scoreboard.Objective arMinObj = getOrRegisterObjective(sb, "wr_autoreset_min", "AutoReset (Min)");
            org.bukkit.scoreboard.Objective arStatusObj = getOrRegisterObjective(sb, "wr_autoreset_status", "AutoReset Status");
            org.bukkit.scoreboard.Objective runDeathsObj = getOrRegisterObjective(sb, "wr_run_deaths", getMsg("run_deaths"));
            org.bukkit.scoreboard.Objective livesLeftObj = getOrRegisterObjective(sb, "wr_lives_left", getMsg("lives_left"));

            int secVal = !autoResetEnabled ? 0 : (int) autoResetRemainingSeconds;
            int minVal = !autoResetEnabled ? 0 : (int) (autoResetRemainingSeconds / 60);
            // Status: 0 = disabled, 1 = running, 2 = paused
            int statusVal = !autoResetEnabled ? 0 : (autoResetPaused ? 2 : 1);
            int livesLeftVal = deathLimit > 0 ? Math.max(0, deathLimit - currentRunDeaths) : 0;

            for (Player p : Bukkit.getOnlinePlayers()) {
                arSecObj.getScore(p.getName()).setScore(secVal);
                arMinObj.getScore(p.getName()).setScore(minVal);
                arStatusObj.getScore(p.getName()).setScore(statusVal);
                runDeathsObj.getScore(p.getName()).setScore(currentRunDeaths);
                livesLeftObj.getScore(p.getName()).setScore(livesLeftVal);
            }
        } catch (Exception ignored) {}
    }

    private String formatAutoResetTime(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, s);
        return String.format("%d:%02d", m, s);
    }

    // --- EVENTS ---
    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        playersDeathLocked.remove(e.getPlayer().getUniqueId());
        if (isResetting && !isDelayingReset) {
            // Reset in progress and delay is over — respawn in limbo
            Location limbo = getLimboSpawn();
            if (limbo != null) e.setRespawnLocation(limbo);
            return;
        }

        // Normal game respawn (or during delay-in phase) - send to game world spawn
        String playerWorld = e.getPlayer().getWorld().getName();
        if (playerWorld.contains(gameWorldName) || playerWorld.equals(limboWorldName)) {
            World game = Bukkit.getWorld(gameWorldName);
            if (game != null && !e.isBedSpawn() && !e.isAnchorSpawn()) {
                Location spawn = game.getSpawnLocation().clone();
                spawn.setX(spawn.getBlockX() + 0.5);
                spawn.setZ(spawn.getBlockZ() + 0.5);
                e.setRespawnLocation(spawn);
            }
        }
    }

    @EventHandler
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        if (isResetting) return; // Don't reset HP during backup load
        if (event.getNewGameMode() == GameMode.SURVIVAL && !event.getPlayer().getWorld().getName().equals(limboWorldName)) {
            event.getPlayer().setHealth(event.getPlayer().getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue());
            event.getPlayer().setFoodLevel(20);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();

        if (timerEnabled && timerRunning && timerScope.equals("INDIVIDUAL") && !playersFinished.contains(p.getUniqueId()) && !playerStartTimes.containsKey(p.getUniqueId())) {
            playerStartTimes.put(p.getUniqueId(), System.currentTimeMillis());
        }


        boolean serverInLimbo = isResetting || isWaitingStartupInLimbo || isLimboAllActive || !isGameReady;

        if (serverInLimbo) {
            String wName = p.getWorld().getName();
            // If server is in limboall mode and player was in game world, save their state so they can resume later
            if (isLimboAllActive && !wName.equals(limboWorldName) && !hasLimboSavedState(p.getUniqueId())) {
                saveLimboState(p);
            }

            if (isWaitingStartupInLimbo) {
                currentRunParticipants.add(p.getUniqueId());
            }

            Location loc = getLimboSpawn();
            p.teleport(loc);
            setupLimboPlayer(p);

            if (isWaitingStartupInLimbo) {
                sendTitleToPlayer(p, "§e⏳", "§7" + getSubtitle(p, "limbo_waiting_startup", "Waiting for game start..."), 10, 70, 20);
            } else if (isLimboAllActive) {
                sendLimboWelcomeMessage(p);
            }
        } else {
            String wName = p.getWorld().getName();

            // Scenario A / Check 1: Gracz ma zapisany stan z Limbo (odłożony ekwipunek)
            if (hasLimboSavedState(p.getUniqueId())) {
                currentRunParticipants.add(p.getUniqueId());
                restoreLimboState(p);
                if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "limbo-leave"));
            } else if (currentRunParticipants.contains(p.getUniqueId())) {
                // Scenario A / Check 2: Gracz brał już udział w bieżącej rozgrywce
                if (wName.equals(limboWorldName)) {
                    // Gracz był w limbo przed startem gry (np. czekał w lobby), a gra już wystartowała
                    World game = Bukkit.getWorld(gameWorldName);
                    if (game != null) {
                        setupGamePlayer(p, game.getSpawnLocation());
                        if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "game-started"));
                    }
                } else {
                    // Gracz był w świecie gry (Overworld / Nether / End) — zostaje na swoim miejscu
                    if (p.isDead()) {
                        p.spigot().respawn();
                        Bukkit.getScheduler().runTaskLater(this, () -> {
                            if (p.isOnline()) {
                                p.setHealth(p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue());
                                p.setFoodLevel(20);
                            }
                        }, 1L);
                    }
                }
            } else if (!wName.equals(limboWorldName) && !wName.equals("world") && p.hasPlayedBefore()) {
                // Scenario A / Check 3: Gracz zalogował się bezpośrednio w wymiarze gry (game_world, nether, the_end)
                // Oznacza to, że wyszedł w trakcie trwania tej gry
                currentRunParticipants.add(p.getUniqueId());
                if (p.isDead()) {
                    p.spigot().respawn();
                    Bukkit.getScheduler().runTaskLater(this, () -> {
                        if (p.isOnline()) {
                            p.setHealth(p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue());
                            p.setFoodLevel(20);
                        }
                    }, 1L);
                }
            } else {
                // Scenario C: Zupełnie nowy gracz w tej rundzie
                if (limboNewPlayersToLimbo) {
                    Location loc = getLimboSpawn();
                    p.teleport(loc);
                    setupLimboPlayer(p);
                    if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "limbo_new_player_notice"));
                } else {
                    World game = Bukkit.getWorld(gameWorldName);
                    if (game != null) {
                        currentRunParticipants.add(p.getUniqueId());
                        setupGamePlayer(p, game.getSpawnLocation());
                        if (!isPlayerSilent(p)) p.sendMessage(getMsg(p, "game-started"));
                    }
                }
            }
        }

        p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());

        syncAllScoreboards();

        // Give boat if water spawn is active and player respawns in/above water
        if (getConfig().getBoolean("give.boat-if-water", true) && waterSpawnActive && !boatGivenPlayers.contains(p.getUniqueId())) {
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (!p.isOnline() || boatGivenPlayers.contains(p.getUniqueId())) return;
                    // Only give boat if player is actually in/above water (not at bed on land)
                    Block below = p.getLocation().getBlock().getRelative(0, -1, 0);
                    Block feet = p.getLocation().getBlock();
                    if (below.getType() == Material.WATER || feet.getType() == Material.WATER) {
                        p.getInventory().addItem(new org.bukkit.inventory.ItemStack(Material.OAK_BOAT));
                        boatGivenPlayers.add(p.getUniqueId());
                    }
                }
            }.runTaskLater(Main.this, 5L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        java.util.UUID uuid = e.getPlayer().getUniqueId();
        org.bukkit.scheduler.BukkitTask task = activeCountdowns.remove(uuid);
        if (task != null) task.cancel();
        boatGivenPlayers.remove(uuid);
        playersDeathLocked.remove(uuid);

        Bukkit.getScheduler().runTaskLater(this, this::syncAllScoreboards, 1L);
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        Player dead = e.getEntity();
        playersDeathLocked.add(dead.getUniqueId());

        if (e.getEntity().getWorld().getName().equals(limboWorldName)) return;
        if (!e.getEntity().getWorld().getName().contains(gameWorldName)) return;

        String path = "players." + dead.getUniqueId();
        int deaths = recordsConfig.getInt(path + ".deaths", 0);
        recordsConfig.set(path + ".deaths", deaths + 1);
        saveRecordsFile();
        syncScoreboard(dead);
        boatGivenPlayers.remove(dead.getUniqueId());

        if (deathLimit > 0) {
            currentRunDeaths++;
            syncAutoResetScoreboard();
            if (currentRunDeaths >= deathLimit) {
                if (!isResetting) {
                    broadcastKey("autoreset_death_limit_reached", "{count}", String.valueOf(deathLimit));
                    startAutoTriggeredReset();
                }
            }
        }
    }

    // --- TIMER TRIGGER EVENTS ---
    @EventHandler
    public void onEntityDeath(EntityDeathEvent e) {
        if (e.getEntity().getKiller() != null) {
            String entityName = e.getEntity().getType().key().asMinimalString();
            checkTimerGoal(e.getEntity().getKiller(), "ENTITY", entityName.toLowerCase());
        }
    }

    @EventHandler
    public void onAdvancementDone(PlayerAdvancementDoneEvent e) {
        if (e.getAdvancement().key().value().startsWith("recipes/")) return;
        String advName = e.getAdvancement().key().asMinimalString();
        checkTimerGoal(e.getPlayer(), "ADVANCEMENT", advName.toLowerCase());
    }

    // Precyzyjne wykrywanie przejścia przez portal (zatrzymanie stopera dopiero po faktycznej teleportacji)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTeleport(PlayerTeleportEvent e) {
        if (isResetting || !timerEnabled || !timerRunning) return;
        if (e.getFrom().getWorld() == null || e.getTo() == null || e.getTo().getWorld() == null) return;

        String from = e.getFrom().getWorld().getName();
        String to = e.getTo().getWorld().getName();

        // Upewniamy się, że gracz faktycznie zmienia świat
        if (from.equalsIgnoreCase(to)) return;

        // Upewniamy się, że teleportacja dotyczy aktywnego świata gry (lub jego wymiarów)
        if (!from.contains(gameWorldName) && !to.contains(gameWorldName)) return;

        PlayerTeleportEvent.TeleportCause cause = e.getCause();
        String portalType = null;

        if (cause == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) {
            portalType = "NETHER";
        } else if (cause == PlayerTeleportEvent.TeleportCause.END_PORTAL) {
            if (from.endsWith("_the_end")) {
                portalType = "OVERWORLD";
            } else {
                portalType = "END";
            }
        } else if (cause == PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            // W silnikach Paper powrót z Endu przez fontannę może mieć przyczynę UNKNOWN
            if (from.endsWith("_the_end")) {
                portalType = "OVERWORLD";
            }
        }

        if (portalType != null) {
            checkTimerGoal(e.getPlayer(), "PORTAL", portalType);
        }
    }

    @EventHandler
    public void onPortal(PlayerPortalEvent e) {
        if(isResetting) return;
        String n = e.getFrom().getWorld().getName();

        if(!n.contains(gameWorldName)) return;

        if (n.equals(gameWorldName)) {
            if(e.getCause()==PlayerTeleportEvent.TeleportCause.NETHER_PORTAL){
                World nether = Bukkit.getWorld(gameWorldName+"_nether");
                if(nether!=null && e.getTo() != null) {
                    Location to = e.getTo().clone();
                    to.setWorld(nether);
                    e.setTo(to);
                }
            } else if(e.getCause()==PlayerTeleportEvent.TeleportCause.END_PORTAL){
                World end = Bukkit.getWorld(gameWorldName+"_the_end");
                if(end!=null) e.setTo(new Location(end, 100, 50, 0));
            }
        } else if (n.equals(gameWorldName+"_nether")) {
            if(e.getCause()==PlayerTeleportEvent.TeleportCause.NETHER_PORTAL){
                World over = Bukkit.getWorld(gameWorldName);
                if(over!=null && e.getTo() != null) {
                    Location to = e.getTo().clone();
                    to.setWorld(over);
                    e.setTo(to);
                }
            }
        } else if (n.equals(gameWorldName+"_the_end")) {
            if(e.getCause()==PlayerTeleportEvent.TeleportCause.END_PORTAL){
                World over = Bukkit.getWorld(gameWorldName);
                if(over!=null) e.setTo(over.getSpawnLocation());
            }
        }
    }

    @EventHandler
    public void onEntityPortal(EntityPortalEvent e) {
        if (isResetting) return;
        if (e.getTo() == null || e.getTo().getWorld() == null) return;

        String n = e.getFrom().getWorld().getName();
        if (!n.contains(gameWorldName)) return;

        if (n.equals(gameWorldName)) {
            if (e.getTo().getWorld().getEnvironment() == World.Environment.NETHER) {
                World nether = Bukkit.getWorld(gameWorldName + "_nether");
                if (nether != null) {
                    Location to = e.getTo().clone();
                    to.setWorld(nether);
                    e.setTo(to);
                }
            } else if (e.getTo().getWorld().getEnvironment() == World.Environment.THE_END) {
                World end = Bukkit.getWorld(gameWorldName + "_the_end");
                if (end != null) e.setTo(new Location(end, 100, 50, 0));
            }
        } else if (n.equals(gameWorldName + "_nether")) {
            if (e.getTo().getWorld().getEnvironment() == World.Environment.NORMAL) {
                World over = Bukkit.getWorld(gameWorldName);
                if (over != null) {
                    Location to = e.getTo().clone();
                    to.setWorld(over);
                    e.setTo(to);
                }
            }
        } else if (n.equals(gameWorldName + "_the_end")) {
            if (e.getTo().getWorld().getEnvironment() == World.Environment.NORMAL) {
                World over = Bukkit.getWorld(gameWorldName);
                if (over != null) e.setTo(over.getSpawnLocation());
            }
        }
    }

    @EventHandler public void onDamage(EntityDamageEvent e) { if (e.getEntity() instanceof Player p) {
        if (p.getWorld().getName().equals(limboWorldName)) { e.setDamage(0); if (e.getCause() == EntityDamageEvent.DamageCause.VOID) { Location loc = getLimboSpawn();
            p.teleportAsync(loc);
            e.setCancelled(true); } } } }
    @EventHandler public void onHit(EntityDamageByEntityEvent e) { if (e.getDamager().getWorld().getName().equals(limboWorldName)) e.setDamage(0); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDamageActionBar(EntityDamageEvent event) {
        if (!damageIndicatorEnabled) return;
        if (!(event.getEntity() instanceof Player victim)) return;
        if (victim.getWorld().getName().equals(limboWorldName)) return;

        double finalDamage = event.getFinalDamage();
        if (finalDamage <= 0.05) return;

        String damageFormatted = String.format(java.util.Locale.US, "%.1f", finalDamage);
        String notification = damageIndicatorFormat
                .replace("{player}", victim.getName())
                .replace("{damage}", damageFormatted);

        setActionBarNotification(notification, damageIndicatorDuration * 1000L);

        if (!timerEnabled || !timerRunning) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!p.getWorld().getName().equals(limboWorldName)) {
                    sendActionBar(p, "");
                }
            }
        }
    }
    @EventHandler public void onHunger(FoodLevelChangeEvent e) { if (e.getEntity().getWorld().getName().equals(limboWorldName)) { e.setCancelled(true); e.setFoodLevel(20); } }
    @EventHandler public void onBreak(BlockBreakEvent e) { 
        if (e.getPlayer().getWorld().getName().equals(limboWorldName) && !e.getPlayer().isOp()) {
            e.setCancelled(true); 
            return;
        }
        if (timerEnabled && timerRunning && timerGoalType.equals("BLOCK") && !e.getPlayer().getWorld().getName().equals(limboWorldName)) {
            String blockKey = e.getBlock().getType().key().asString().toLowerCase(); // e.g. "minecraft:obsidian"
            checkTimerGoal(e.getPlayer(), "BLOCK", blockKey);
        }
    }
    @EventHandler public void onPlace(BlockPlaceEvent e) { if (e.getPlayer().getWorld().getName().equals(limboWorldName) && !e.getPlayer().isOp()) e.setCancelled(true); }

    private boolean handleLimboSubcommands(CommandSender sender, String[] args) {
        if (args.length < 2) return false;
        String sub0 = args[1].toLowerCase();

        // delay <in> <out>
        if (sub0.equals("delay")) {
            if (hasPerm(sender, "worldreset.limbo.all")) return noPerm(sender, "worldreset.limbo.all");
            if (args.length < 4) {
                sender.sendMessage(getMsg(sender, "current_delays_in") + limboDelayIn + "s §7| §e" + getMsgRaw(sender, "out") + limboDelayOut + "s");
                sender.sendMessage(getMsg(sender, "usage_wr_limbo_delay"));
                return true;
            }
            try {
                int delayIn = Integer.parseInt(args[2]);
                int delayOut = Integer.parseInt(args[3]);
                if (delayIn < 0 || delayOut < 0) { sender.sendMessage(getMsg(sender, "delay_values_must_be")); return true; }
                limboDelayIn = delayIn; limboDelayOut = delayOut;
                getConfig().set("limbo.delay-in", delayIn); getConfig().set("limbo.delay-out", delayOut); saveConfig();
                sender.sendMessage(getMsg(sender, "limbo_delays_set_in") + delayIn + "s §7| §e" + getMsgRaw(sender, "out_1") + delayOut + "s");
            } catch (NumberFormatException e) { sender.sendMessage(getMsg(sender, "invalid_number")); }
            return true;
        }

        // status
        if (sub0.equals("status")) {
            if (hasPerm(sender, "worldreset.limbo.all")) return noPerm(sender, "worldreset.limbo.all");
            sender.sendMessage(getMsgRaw(sender, "status_limbo_header"));
            sender.sendMessage(getMsgRaw(sender, "status_limbo_delays").replace("{in}", String.valueOf(limboDelayIn)).replace("{out}", String.valueOf(limboDelayOut)));
            sender.sendMessage(getMsgRaw(sender, "status_limbo_newplayers").replace("{status}", getStatusLabel(sender, limboNewPlayersToLimbo)));
            sender.sendMessage(getMsgRaw(sender, "status_limbo_startup").replace("{status}", getStatusLabel(sender, limboStartInLimbo)));
            sender.sendMessage(getMsgRaw(sender, "status_divider"));
            return true;
        }

        // newplayers [enable|disable|status]
        if (sub0.equals("newplayers") || sub0.equals("new") || sub0.equals("newplayer")) {
            if (hasPerm(sender, "worldreset.limbo.all")) return noPerm(sender, "worldreset.limbo.all");
            if (args.length >= 3) {
                String sub = args[2].toLowerCase();
                if (sub.equals("enable") || sub.equals("on") || sub.equals("true") || sub.equals("1")) {
                    limboNewPlayersToLimbo = true;
                } else if (sub.equals("disable") || sub.equals("off") || sub.equals("false") || sub.equals("0")) {
                    limboNewPlayersToLimbo = false;
                } else if (sub.equals("status") || sub.equals("info")) {
                    sender.sendMessage(getMsg(sender, "limbo_newplayers_status").replace("{status}", getStatusLabel(sender, limboNewPlayersToLimbo)));
                    return true;
                } else {
                    sender.sendMessage(getMsg(sender, "usage_wr_limbo_newplayers"));
                    return true;
                }
            } else {
                limboNewPlayersToLimbo = !limboNewPlayersToLimbo;
            }
            getConfig().set("limbo.new-players-to-limbo", limboNewPlayersToLimbo);
            saveConfig();
            sender.sendMessage(getMsg(sender, limboNewPlayersToLimbo ? "limbo_newplayers_enabled" : "limbo_newplayers_disabled"));
            return true;
        }

        // startup [enable|disable|status]
        if (sub0.equals("startup") || sub0.equals("boot") || sub0.equals("startinlimbo")) {
            if (hasPerm(sender, "worldreset.limbo.all")) return noPerm(sender, "worldreset.limbo.all");
            if (args.length >= 3) {
                String sub = args[2].toLowerCase();
                if (sub.equals("enable") || sub.equals("on") || sub.equals("true") || sub.equals("1")) {
                    limboStartInLimbo = true;
                } else if (sub.equals("disable") || sub.equals("off") || sub.equals("false") || sub.equals("0")) {
                    limboStartInLimbo = false;
                } else if (sub.equals("status") || sub.equals("info")) {
                    sender.sendMessage(getMsg(sender, "limbo_startup_status").replace("{status}", getStatusLabel(sender, limboStartInLimbo)));
                    return true;
                } else {
                    sender.sendMessage(getMsg(sender, "usage_wr_limbo_startup"));
                    return true;
                }
            } else {
                limboStartInLimbo = !limboStartInLimbo;
            }
            getConfig().set("limbo.start-in-limbo", limboStartInLimbo);
            saveConfig();
            sender.sendMessage(getMsg(sender, limboStartInLimbo ? "limbo_startup_enabled" : "limbo_startup_disabled"));
            return true;
        }

        return false;
    }

    // --- COMMANDS ---
    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        currentSender.set(sender);
        try {
            if (args.length > 0) {
            String arg = args[0].toLowerCase();

            // /wr <command> help — show help for that command
            if (args.length >= 2 && (args[1].equalsIgnoreCase("help") || args[1].equals("?"))) {
                String helpLine = getHelpForCommand(sender, arg);
                if (helpLine != null) {
                    String lang = getSenderLang(sender);
                    String title = getHelpTopicTitle(arg, lang);
                    String helpPrefix = "pl".equals(lang) ? "Pomoc: " : ("de".equals(lang) ? "Hilfe: " : "Help: ");
                    sender.sendMessage("§8§m------§8[ §b§lWorldReset " + helpPrefix + title + " §8]§m------");
                    sender.sendMessage(helpLine);
                    sender.sendMessage("§8§m----------------------------");
                    return true;
                }
            }

            switch (arg) {
                case "help", "?" -> {
                    if (args.length >= 2) {
                        String topic = args[1].toLowerCase();
                        String helpLine = getHelpForCommand(sender, topic);
                        if (helpLine != null) {
                            String lang = getSenderLang(sender);
                            String title = getHelpTopicTitle(topic, lang);
                            String helpPrefix = "pl".equals(lang) ? "Pomoc: " : ("de".equals(lang) ? "Hilfe: " : "Help: ");
                            sender.sendMessage("§8§m------§8[ §b§lWorldReset " + helpPrefix + title + " §8]§m------");
                            sender.sendMessage(helpLine);
                            sender.sendMessage("§8§m----------------------------");
                        } else {
                            sender.sendMessage(getMsg(sender, "cmd-unknown").replace("{v1}", String.valueOf(topic)));
                        }
                    } else {
                        sendFullHelp(sender);
                    }
                    return true;
                }
                case "reload" -> {
                    if (hasPerm(sender, "worldreset.admin")) return noPerm(sender, "worldreset.admin");
                    loadConfigValues();
                    loadLanguage();
                    sender.sendMessage(getMsg("configuration_and_languages_reloaded"));
                    return true;
                }
                case "start", "begin" -> {
                    if (hasPerm(sender, "worldreset.start") && hasPerm(sender, "worldreset.reset")) return noPerm(sender, "worldreset.start");
                    boolean inLimboWaiting = isWaitingStartupInLimbo || !isGameReady || isLimboAllActive;
                    int playersInLimboCount = 0;
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        if (online.getWorld().getName().equals(limboWorldName)) {
                            playersInLimboCount++;
                        }
                    }

                    if (!inLimboWaiting && playersInLimboCount == 0) {
                        sender.sendMessage(getMsg(sender, "game_already_running"));
                        return true;
                    }

                    isWaitingStartupInLimbo = false;
                    isGameReady = true;
                    isLimboAllActive = false;

                    World game = Bukkit.getWorld(gameWorldName);
                    if (game == null) {
                        sender.sendMessage(getMsg(sender, "game_world_not_found"));
                        return true;
                    }

                    Location spawn = game.getSpawnLocation();
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        currentRunParticipants.add(online.getUniqueId());
                        if (online.getWorld().getName().equals(limboWorldName)) {
                            if (activeCountdowns.containsKey(online.getUniqueId())) {
                                skipCountdown(online);
                                online.clearTitle();
                            }
                            if (hasLimboSavedState(online.getUniqueId())) {
                                restoreLimboState(online);
                            } else {
                                setupGamePlayer(online, spawn);
                            }
                        }
                    }

                    if (timerEnabled && !timerRunning) {
                        startTimer();
                    }

                    broadcastKey("game-started");
                    return true;
                }
                case "reset" -> {
                    if (hasPerm(sender, "worldreset.reset")) return noPerm(sender, "worldreset.reset");
                    if (isResetting) {
                        sender.sendMessage(getMsg("already-resetting"));
                        return true;
                    }

                    if (args.length >= 2) {
                        try {
                            int delayIn = Integer.parseInt(args[1]);
                            int delayOut = args.length >= 3 ? Integer.parseInt(args[2]) : 0;

                            if (delayIn <= 0 && delayOut <= 0) {
                                startReset();
                            } else if (delayIn <= 0) {
                                startResetWithDelayOut(delayOut);
                            } else {
                                List<Player> allPlayers = new ArrayList<>(Bukkit.getOnlinePlayers());
                                final int finalDelayOut = delayOut;
                                startCountdown(allPlayers, delayIn, "reset-countdown", () -> {
                                    if (finalDelayOut > 0) {
                                        startResetWithDelayOut(finalDelayOut);
                                    } else {
                                        startReset();
                                    }
                                });
                                String msg;
                                if (delayOut > 0) {
                                    msg = getMsg("reset-scheduled-with-delayout")
                                            .replace("{v1}", String.valueOf(delayIn))
                                            .replace("{v2}", String.valueOf(delayOut));
                                } else {
                                    msg = getMsg("reset-scheduled")
                                            .replace("{v1}", String.valueOf(delayIn));
                                }
                                sender.sendMessage(msg);
                            }
                        } catch (NumberFormatException e) {
                            sender.sendMessage(getMsg("usage_wr_reset_delayin"));
                        }
                    } else {
                        startReset();
                    }
                    return true;
                }
                case "limbo" -> {
                    if (isResetting) {
                        sender.sendMessage(getMsg("already-resetting"));
                        return true;
                    }

                    if (handleLimboSubcommands(sender, args)) {
                        return true;
                    }

                    // /wr limbo (self, no args)
                    if (args.length == 1) {
                        if (!(sender instanceof Player p)) {
                            sender.sendMessage(getMsg(sender, "cmd_only_players_silent"));
                            return true;
                        }
                        if (hasPerm(p, "worldreset.limbo.self")) return noPerm(p, "worldreset.limbo.self");
                        toggleLimboForPlayer(p, sender, 0);
                        return true;
                    }

                    String arg1 = args[1];

                    // /wr limbo <delay> on self
                    boolean isNumber = false;
                    int parsedDelay = 0;
                    try {
                        parsedDelay = Integer.parseInt(arg1);
                        isNumber = true;
                    } catch (NumberFormatException ignored) {}

                    if (isNumber) {
                        if (!(sender instanceof Player p)) {
                            sender.sendMessage(getMsg(sender, "cmd_only_players_silent"));
                            return true;
                        }
                        if (hasPerm(p, "worldreset.limbo.self")) return noPerm(p, "worldreset.limbo.self");
                        toggleLimboForPlayer(p, sender, Math.max(0, parsedDelay));
                        return true;
                    }

                    // /wr limbo <gracz> [delay]
                    if (hasPerm(sender, "worldreset.limbo.others")) return noPerm(sender, "worldreset.limbo.others");
                    Player target = Bukkit.getPlayerExact(arg1);
                    if (target == null) {
                        sender.sendMessage(getMsg("player-not-found").replace("{v1}", String.valueOf(arg1)));
                        return true;
                    }

                    int manualDelay = 0;
                    if (args.length >= 3) {
                        try {
                            manualDelay = Math.max(0, Integer.parseInt(args[2]));
                        } catch (NumberFormatException e) {
                            sender.sendMessage(getMsg(sender, "invalid_number"));
                            return true;
                        }
                    }

                    toggleLimboForPlayer(target, sender, manualDelay);
                    return true;
                }
                case "limboall", "limboALL" -> {
                    if (isResetting) {
                        sender.sendMessage(getMsg("already-resetting"));
                        return true;
                    }

                    if (handleLimboSubcommands(sender, args)) {
                        return true;
                    }

                    if (hasPerm(sender, "worldreset.limbo.all")) return noPerm(sender, "worldreset.limbo.all");

                    int manualDelay = 0;
                    if (args.length >= 2) {
                        try {
                            manualDelay = Math.max(0, Integer.parseInt(args[1]));
                        } catch (NumberFormatException e) {
                            sender.sendMessage(getMsg(sender, "usage_wr_limboall"));
                            return true;
                        }
                    }

                    // WYŁĄCZNIK: przenosi do Limbo tylko graczy, którzy nie są jeszcze w Limbo
                    List<Player> playersToLimbo = new ArrayList<>();
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        if (!online.getWorld().getName().equals(limboWorldName)) {
                            playersToLimbo.add(online);
                        }
                    }

                    if (playersToLimbo.isEmpty()) {
                        sender.sendMessage(getMsg(sender, "limbo_all_already"));
                        return true;
                    }

                    isLimboAllActive = true;

                    for (Player target : playersToLimbo) {
                        toggleLimboForPlayer(target, sender, manualDelay);
                    }
                    return true;
                }
                case "silent" -> {
                    if (!(sender instanceof Player p)) {
                        sender.sendMessage(getMsg(sender, "cmd_only_players_silent"));
                        return true;
                    }
                    boolean currentSilent = playerSilent.getOrDefault(p.getUniqueId(), !getConfig().getBoolean("broadcast-messages", true));
                    if (args.length < 2) {
                        boolean newSilent = !currentSilent;
                        playerSilent.put(p.getUniqueId(), newSilent);
                        saveUserData();
                        p.sendMessage(getMsg(p, newSilent ? "silent_player_on" : "silent_player_off"));
                        return true;
                    }
                    String sub = args[1].toLowerCase();
                    if (isEnableAlias(sub)) {
                        playerSilent.put(p.getUniqueId(), true);
                        saveUserData();
                        p.sendMessage(getMsg(p, "silent_player_on"));
                    } else if (isDisableAlias(sub)) {
                        playerSilent.put(p.getUniqueId(), false);
                        saveUserData();
                        p.sendMessage(getMsg(p, "silent_player_off"));
                    } else if (sub.equals("status")) {
                        p.sendMessage(getMsg(p, "silent_player_status").replace("{status}", getStatusLabelUpper(p, currentSilent)));
                    } else {
                        p.sendMessage(getMsg(p, "usage_wr_silent"));
                    }
                    return true;
                }
                case "silentall", "silentALL" -> {
                    if (hasPerm(sender, "worldreset.silent.all") && hasPerm(sender, "worldreset.silent")) return noPerm(sender, "worldreset.silent.all");
                    boolean currentGlobalSilent = !getConfig().getBoolean("broadcast-messages", true);
                    if (args.length < 2) {
                        boolean newGlobalSilent = !currentGlobalSilent;
                        getConfig().set("broadcast-messages", !newGlobalSilent);
                        saveConfig();
                        sender.sendMessage(getMsg(sender, newGlobalSilent ? "silent_all_on" : "silent_all_off"));
                        return true;
                    }
                    String sub = args[1].toLowerCase();
                    if (isEnableAlias(sub)) {
                        getConfig().set("broadcast-messages", false);
                        saveConfig();
                        sender.sendMessage(getMsg(sender, "silent_all_on"));
                    } else if (isDisableAlias(sub)) {
                        getConfig().set("broadcast-messages", true);
                        saveConfig();
                        sender.sendMessage(getMsg(sender, "silent_all_off"));
                    } else if (sub.equals("status")) {
                        sender.sendMessage(getMsg(sender, "silent_all_status").replace("{status}", getStatusLabelUpper(sender, currentGlobalSilent)));
                    } else {
                        sender.sendMessage(getMsg(sender, "usage_wr_silentall"));
                    }
                    return true;
                }
                case "death" -> {
                    if (hasPerm(sender, "worldreset.death")) return noPerm(sender, "worldreset.death");
                    if (args.length >= 2) {
                        String sub = args[1].toLowerCase();
                        if (isEnableAlias(sub)) {
                            deathLimit = 1;
                        } else if (isDisableAlias(sub)) {
                            deathLimit = 0;
                        } else {
                            try {
                                int limit = Integer.parseInt(sub);
                                deathLimit = Math.max(0, limit);
                            } catch (NumberFormatException e) {
                                sender.sendMessage(getMsg("death-invalid-number"));
                                return true;
                            }
                        }
                    } else {
                        // Toggle: if > 0, set 0; if 0, set 1
                        deathLimit = deathLimit > 0 ? 0 : 1;
                    }
                    getConfig().set("death-limit", deathLimit);
                    getConfig().set("reset-on-death", deathLimit > 0);
                    saveConfig();
                    if (deathLimit > 0) {
                        sender.sendMessage(getMsg("death-mode-enabled").replace("{v1}", String.valueOf(deathLimit)));
                    } else {
                        sender.sendMessage(getMsg("death-mode-disabled"));
                    }
                    syncAutoResetScoreboard();
                    syncAllScoreboards();
                    return true;
                }
                case "seed" -> {
                    if (args.length >= 2) {
                        String sub = args[1].toLowerCase();
                        if (sub.equals("clear") || (!isEnableAlias(sub) && !isDisableAlias(sub) && !sub.equals("status") && !sub.equals("copy"))) {
                            if (hasPerm(sender, "worldreset.seed.config")) return noPerm(sender, "worldreset.seed.config");
                        } else {
                            if (hasPerm(sender, "worldreset.seed.use")) return noPerm(sender, "worldreset.seed.use");
                        }
                    } else {
                        if (hasPerm(sender, "worldreset.seed.use")) return noPerm(sender, "worldreset.seed.use");
                    }

                    if (args.length == 1) {
                        // Toggle
                        boolean current = getConfig().getBoolean("seed.use-fixed", false);
                        boolean newVal = !current;
                        getConfig().set("seed.use-fixed", newVal);
                        saveConfig();
                        if (newVal) {
                            String val = getConfig().getString("seed.value", "");
                            sender.sendMessage(getMsg("seed-set").replace("{seed}", val.isEmpty() ? "(empty)" : val));
                        } else {
                            sender.sendMessage(getMsg("seed-random"));
                        }
                        return true;
                    }

                    String sub = args[1].toLowerCase();

                    if (isEnableAlias(sub)) {
                        getConfig().set("seed.use-fixed", true);
                        saveConfig();
                        String val = getConfig().getString("seed.value", "");
                        sender.sendMessage(getMsg("seed-set").replace("{seed}", val.isEmpty() ? "(empty)" : val));
                    } else if (isDisableAlias(sub)) {
                        getConfig().set("seed.use-fixed", false);
                        saveConfig();
                        sender.sendMessage(getMsg("seed-random"));
                    } else if (sub.equals("clear")) {
                        getConfig().set("seed.use-fixed", false);
                        getConfig().set("seed.value", "");
                        saveConfig();
                        sender.sendMessage(getMsg(sender, "seed_cleared"));
                    } else if (sub.equals("copy")) {
                        // Copy current world seed to fixed seed config
                        World game = Bukkit.getWorld(gameWorldName);
                        if (game != null) {
                            String seedVal = String.valueOf(game.getSeed());
                            getConfig().set("seed.use-fixed", true);
                            getConfig().set("seed.value", seedVal);
                            saveConfig();
                            sender.sendMessage(getMsg(sender, "seed_copied").replace("{seed}", seedVal));
                        } else {
                            sender.sendMessage(getMsg(sender, "seed_no_world"));
                        }
                    } else if (sub.equals("status") || sub.equals("info")) {
                        boolean fixedSeed = getConfig().getBoolean("seed.use-fixed", false);
                        String seedVal = getConfig().getString("seed.value", "");
                        sender.sendMessage(getMsgRaw(sender, "status_seed_header"));
                        String modeStr = fixedSeed ? getMsgRaw(sender, "status_seed_fixed") : getMsgRaw(sender, "status_seed_random");
                        sender.sendMessage(getMsgRaw(sender, "status_seed_mode").replace("{mode}", modeStr));
                        String valStr = seedVal.isEmpty() ? getMsgRaw(sender, "status_seed_not_set") : "§f" + seedVal;
                        sender.sendMessage(getMsgRaw(sender, "status_seed_config_val").replace("{value}", valStr));
                        World game = Bukkit.getWorld(gameWorldName);
                        if (game != null) {
                            sender.sendMessage(getMsgRaw(sender, "status_seed_active").replace("{seed}", String.valueOf(game.getSeed())));
                        }
                        sender.sendMessage(getMsgRaw(sender, "status_divider"));
                    } else {
                        // Set seed value
                        getConfig().set("seed.use-fixed", true);
                        getConfig().set("seed.value", sub);
                        saveConfig();
                        sender.sendMessage(getMsg(sender, "seed-set").replace("{seed}", sub));
                    }
                    return true;
                }
                case "give" -> {
                    if (hasPerm(sender, "worldreset.give")) return noPerm(sender, "worldreset.give");
                    if (args.length >= 2) {
                        String item = args[1].toLowerCase();
                        if (item.equals("boat")) {
                            if (args.length >= 3) {
                                String val = args[2].toLowerCase();
                                if (isEnableAlias(val)) {
                                    getConfig().set("give.boat-if-water", true);
                                    saveConfig();
                                    sender.sendMessage(getMsg("boat_if_water_enabled"));
                                } else if (isDisableAlias(val)) {
                                    getConfig().set("give.boat-if-water", false);
                                    saveConfig();
                                    sender.sendMessage(getMsg("boat_if_water_disabled"));
                                } else {
                                    sender.sendMessage(getMsg("usage_wr_give_boat"));
                                }
                            } else {
                                boolean current = getConfig().getBoolean("give.boat-if-water", true);
                                boolean newState = !current;
                                getConfig().set("give.boat-if-water", newState);
                                saveConfig();
                                sender.sendMessage(newState ? getMsg("boat_if_water_enabled") : getMsg("boat_if_water_disabled"));
                            }
                        } else if (item.equals("wood")) {
                            if (args.length >= 3) {
                                String val = args[2].toLowerCase();
                                if (val.equals("status")) {
                                    boolean enabled = getConfig().getBoolean("give.wood-if-underground", true);
                                    int amount = getConfig().getInt("give.wood-amount", 5);
                                    sender.sendMessage(getMsg(sender, "wood_if_underground") + (enabled ? "§a" + amount : "§c" + getMsgRaw(sender, "disabled_1")));
                                    return true;
                                } else if (isEnableAlias(val)) {
                                    getConfig().set("give.wood-if-underground", true);
                                    saveConfig();
                                    int amount = getConfig().getInt("give.wood-amount", 5);
                                    sender.sendMessage(getMsg("wood-enabled").replace("{v1}", String.valueOf(amount)));
                                } else if (isDisableAlias(val) || val.equals("0")) {
                                    getConfig().set("give.wood-if-underground", false);
                                    getConfig().set("give.wood-amount", 0);
                                    saveConfig();
                                    sender.sendMessage(getMsg("wood_if_underground_disabled"));
                                } else {
                                    try {
                                        int amount = Integer.parseInt(val);
                                        amount = Math.max(0, Math.min(amount, 64));
                                        if (amount == 0) {
                                            getConfig().set("give.wood-if-underground", false);
                                            getConfig().set("give.wood-amount", 0);
                                            saveConfig();
                                            sender.sendMessage(getMsg("wood_if_underground_disabled_1"));
                                        } else {
                                            getConfig().set("give.wood-if-underground", true);
                                            getConfig().set("give.wood-amount", amount);
                                            saveConfig();
                                            sender.sendMessage(getMsg("wood-amount").replace("{v1}", String.valueOf(amount)));
                                        }
                                    } catch (NumberFormatException e) {
                                        sender.sendMessage(getMsg("usage_wr_give_wood_1"));
                                    }
                                }
                            } else {
                                sender.sendMessage(getMsg("usage_wr_give_wood"));
                            }
                        } else {
                            sender.sendMessage(getMsg("usage_wr_give_boatwood"));
                        }
                    } else {
                        sender.sendMessage(getMsg("usage_wr_give_boatwood"));
                    }
                    return true;
                }
                case "language", "lang" -> {
                    if (!(sender instanceof Player p)) {
                        sender.sendMessage(getMsg(sender, "cmd_only_players_lang"));
                        return true;
                    }
                    String current = playerLanguages.get(p.getUniqueId());
                    if (current == null) {
                        current = getConfig().getString("language", "en");
                    }
                    if (args.length < 2) {
                        String target = getNextLanguage(current);
                        playerLanguages.put(p.getUniqueId(), target);
                        saveUserData();
                        p.sendMessage(getMsg(p, "language_player_changed").replace("{lang}", target.toUpperCase()));
                        return true;
                    }
                    String l = args[1].toLowerCase();
                    if (l.equals("en") || l.equals("de") || l.equals("pl")) {
                        playerLanguages.put(p.getUniqueId(), l);
                        saveUserData();
                        p.sendMessage(getMsg(p, "language_player_changed").replace("{lang}", l.toUpperCase()));
                    } else {
                        p.sendMessage(getMsg(p, "language-invalid"));
                    }
                    return true;
                }
                case "languageall", "languageALL", "langall" -> {
                    if (hasPerm(sender, "worldreset.language.all") && hasPerm(sender, "worldreset.language")) return noPerm(sender, "worldreset.language.all");
                    String current = getConfig().getString("language", "en");
                    if (args.length < 2) {
                        String target = getNextLanguage(current);
                        getConfig().set("language", target);
                        saveConfig();
                        loadLanguage();
                        sender.sendMessage(getMsg(sender, "language_all_changed").replace("{lang}", target.toUpperCase()));
                        return true;
                    }
                    String l = args[1].toLowerCase();
                    if (l.equals("en") || l.equals("de") || l.equals("pl")) {
                        getConfig().set("language", l);
                        saveConfig();
                        loadLanguage();
                        sender.sendMessage(getMsg(sender, "language_all_changed").replace("{lang}", l.toUpperCase()));
                    } else {
                        sender.sendMessage(getMsg(sender, "language-invalid"));
                    }
                    return true;
                }
                case "filter" -> {
                    if (args.length >= 2) {
                        String sub = args[1].toLowerCase();
                        if (sub.equals("clear") || sub.equals("structure") || sub.equals("biome") || sub.equals("attempts")) {
                            if (hasPerm(sender, "worldreset.filter.config")) return noPerm(sender, "worldreset.filter.config");
                        } else {
                            if (hasPerm(sender, "worldreset.filter.use")) return noPerm(sender, "worldreset.filter.use");
                        }
                    } else {
                        if (hasPerm(sender, "worldreset.filter.use")) return noPerm(sender, "worldreset.filter.use");
                    }

                    if (args.length == 1) {
                        // Toggle filter enabled state
                        boolean current = getConfig().getBoolean("filter.enabled", true);
                        boolean newVal = !current;
                        getConfig().set("filter.enabled", newVal);
                        saveConfig();
                        sender.sendMessage(newVal ? (getMsg("filters_enabled")) : (getMsg("filters_disabled_values_preserved")));
                        return true;
                    }

                    String filterSub = args[1].toLowerCase();

                    if (filterSub.equals("status")) {
                        boolean filterEnabled = getConfig().getBoolean("filter.enabled", true);
                        String filterStruct = getConfig().getString("filter.structure", "");
                        String filterBiome = getConfig().getString("filter.biome", "");
                        String displayBiome = filterBiome;
                        switch (filterBiome) {
                            case "OCEAN_ALL" -> displayBiome = "OCEANS";
                            case "FOREST_ALL" -> displayBiome = "FORESTS";
                            case "MOUNTAIN_ALL" -> displayBiome = "MOUNTAINS";
                            case "CAVE_ALL" -> displayBiome = "CAVES";
                            case "DESERT_ALL" -> displayBiome = "DESERTS";
                            case "TAIGA_ALL" -> displayBiome = "TAIGAS";
                            case "RIVER_ALL" -> displayBiome = "RIVERS";
                            case "JUNGLE_ALL" -> displayBiome = "JUNGLES";
                            case "SAVANNA_ALL" -> displayBiome = "SAVANNAS";
                            case "SWAMP_ALL" -> displayBiome = "SWAMPS";
                            case "PLAINS_ALL" -> displayBiome = "PLAINS";
                        }
                        boolean fixedSeed = getConfig().getBoolean("seed.use-fixed", false);
                        String seedVal = getConfig().getString("seed.value", "");

                        sender.sendMessage(getMsgRaw(sender, "status_filter_header"));
                        sender.sendMessage(getMsgRaw(sender, "status_filter_enabled").replace("{status}", getYesNo(sender, filterEnabled)));
                        String noneStr = getMsgRaw(sender, "status_filter_none");
                        sender.sendMessage(getMsgRaw(sender, "status_filter_structure").replace("{structure}", filterStruct.isEmpty() ? noneStr : "§a" + filterStruct));
                        sender.sendMessage(getMsgRaw(sender, "status_filter_biome").replace("{biome}", filterBiome.isEmpty() ? noneStr : "§a" + displayBiome));
                        sender.sendMessage(getMsgRaw(sender, "status_filter_attempts").replace("{attempts}", String.valueOf(getConfig().getInt("filter.attempts", 5))));
                        String seedInfo = fixedSeed ? "§e" + seedVal + " §7(" + getMsgRaw(sender, "status_filter_fixed_tag") + ")" : getMsgRaw(sender, "status_seed_random");
                        sender.sendMessage(getMsgRaw(sender, "status_filter_config_seed").replace("{seed_info}", seedInfo));
                        World game = Bukkit.getWorld(gameWorldName);
                        if (game != null) {
                            sender.sendMessage(getMsgRaw(sender, "status_filter_active_seed").replace("{seed}", String.valueOf(game.getSeed())));
                        }
                        sender.sendMessage(getMsgRaw(sender, "status_divider"));
                        return true;
                    }

                    if (isEnableAlias(filterSub)) {
                        getConfig().set("filter.enabled", true);
                        saveConfig();
                        sender.sendMessage(getMsg("filters_enabled_1"));
                        return true;
                    }
                    if (isDisableAlias(filterSub)) {
                        getConfig().set("filter.enabled", false);
                        saveConfig();
                        sender.sendMessage(getMsg("filters_disabled_values_preserved_1"));
                        return true;
                    }

                    // /wr filter clear — clear filters AND seed
                    if (filterSub.equals("clear")) {
                        getConfig().set("filter.structure", "");
                        getConfig().set("filter.biome", "");
                        getConfig().set("seed.use-fixed", false);
                        saveConfig();
                        sender.sendMessage(getMsg("filter-disabled"));
                        sender.sendMessage(getMsg("fixed_seed_disabled_next"));
                        return true;
                    }

                    if (filterSub.equals("attempts")) {
                        if (args.length < 3) {
                            int current = getConfig().getInt("filter.attempts", 5);
                            sender.sendMessage((getMsg("filter_attempts")) + current);
                            return true;
                        }
                        try {
                            int val = Math.max(0, Integer.parseInt(args[2]));
                            getConfig().set("filter.attempts", val);
                            saveConfig();
                            sender.sendMessage((getMsg("filter_attempts_set_to")) + val);
                        } catch (NumberFormatException e) {
                            sender.sendMessage(getMsg("usage_wr_filter_attempts"));
                        }
                        return true;
                    }

                    if (args.length < 3) {
                        sender.sendMessage(getMsg("usage_wr_filter_structurebiomeattempts"));
                        return true;
                    }

                    String type = args[1].toLowerCase();
                    String value = args[2].toUpperCase();

                    if (type.equals("structure")) {
                        if (value.equals("CLEAR")) {
                            getConfig().set("filter.structure", "");
                            saveConfig();
                            sender.sendMessage(getMsg("structure_filter_cleared"));
                        } else {
                            if (getStructuresFromName(value).isEmpty()) {
                                sender.sendMessage(getMsg("invalid_structure_name_try"));
                                return true;
                            }
                            getConfig().set("filter.structure", value);
                            getConfig().set("filter.biome", ""); // AUTO CLEAR BIOME
                            saveConfig();
                            sender.sendMessage(getMsg("filter-struct-set").replace("{struct}", value));
                        }
                    } else if (type.equals("biome") || type.equals("biom") || type.equals("bioms")) {
                        if (value.equals("CLEAR")) {
                            getConfig().set("filter.biome", "");
                            saveConfig();
                            sender.sendMessage(getMsg("biome_filter_cleared"));
                        } else {
                            String finalBiome = value;
                            String displayBiome = value;
                            if (args.length >= 4) {
                                finalBiome = args[3].toUpperCase();
                                displayBiome = value + " (" + args[3].toUpperCase() + ")";
                            } else {
                                switch (value) {
                                    case "OCEANS" -> finalBiome = "OCEAN_ALL";
                                    case "FORESTS" -> finalBiome = "FOREST_ALL";
                                    case "MOUNTAINS" -> finalBiome = "MOUNTAIN_ALL";
                                    case "CAVES" -> finalBiome = "CAVE_ALL";
                                    case "DESERTS" -> finalBiome = "DESERT_ALL";
                                    case "TAIGAS" -> finalBiome = "TAIGA_ALL";
                                    case "RIVERS" -> finalBiome = "RIVER_ALL";
                                    case "JUNGLES" -> finalBiome = "JUNGLE_ALL";
                                    case "SAVANNAS" -> finalBiome = "SAVANNA_ALL";
                                    case "SWAMPS" -> finalBiome = "SWAMP_ALL";
                                    case "PLAINS" -> finalBiome = "PLAINS_ALL";
                                }
                            }

                            java.util.List<String> resolved = resolveMetaBiomes(finalBiome);
                            boolean isValid = false;
                            for (String r : resolved) {
                                if (Registry.BIOME.get(NamespacedKey.minecraft(r.toLowerCase())) != null) {
                                    isValid = true;
                                    break;
                                }
                            }
                            if (!isValid) {
                                sender.sendMessage(getMsg("invalid_biome_name_try"));
                                return true;
                            }
                            getConfig().set("filter.biome", finalBiome);
                            getConfig().set("filter.structure", ""); // AUTO CLEAR STRUCTURE
                            saveConfig();
                            sender.sendMessage(getMsg("filter-biome-set").replace("{biome}", displayBiome));
                        }
                    } else {
                        sender.sendMessage(getMsg("usage_wr_filter_structurebiome"));
                    }

                    if (getConfig().getString("filter.structure", "").isEmpty() && getConfig().getString("filter.biome", "").isEmpty()) {
                        sender.sendMessage(getMsg("filter-disabled"));
                    }

                    return true;
                }
                case "timer" -> {
                    if (args.length < 2) {
                        sender.sendMessage(getMsg("usage_wr_timer_startpauseresetenabledisablemodescopegoal"));
                        return true;
                    }
                    String sub = args[1].toLowerCase();
                    if (sub.equals("mode") || sub.equals("scope") || sub.equals("goal")) {
                        if (hasPerm(sender, "worldreset.timer.config")) return noPerm(sender, "worldreset.timer.config");
                    } else {
                        if (hasPerm(sender, "worldreset.timer.use")) return noPerm(sender, "worldreset.timer.use");
                    }

                    if (sub.equals("start")) {
                        if (!timerEnabled) {
                            getConfig().set("timer.enabled", true);
                            saveConfig();
                            timerEnabled = true;
                            sender.sendMessage(getMsg("timer-auto-enabled"));
                        }
                        startTimer();
                        return true;
                    } else if (sub.equals("pause")) {
                        stopTimer();
                        return true;
                    } else if (sub.equals("reset")) {
                        if (!timerEnabled) {
                            getConfig().set("timer.enabled", true);
                            saveConfig();
                            timerEnabled = true;
                            sender.sendMessage(getMsg("timer-auto-enabled"));
                        }
                        resetAndStartTimer();
                        broadcastKey("timer_manually_reset_to");
                        return true;
                    } else if (isEnableAlias(sub)) {
                        getConfig().set("timer.enabled", true);
                        saveConfig();
                        timerEnabled = true;
                        sender.sendMessage(getMsg("timer-enabled"));
                        return true;
                    } else if (isDisableAlias(sub)) {
                        stopTimer(true); // Najpierw pauzujemy, żeby zabić ewentualne taski
                        getConfig().set("timer.enabled", false);
                        saveConfig();
                        timerEnabled = false;
                        // Czyszczenie Action Bara dla wszystkich po wyłączeniu
                        for (Player p : Bukkit.getOnlinePlayers()) {
                            p.sendActionBar(Component.empty());
                        }
                        sender.sendMessage(getMsg("timer-disabled"));
                        return true;
                    } else if (sub.equals("mode")) {
                        if (args.length < 3) return true;
                        String mode = args[2].toUpperCase();
                        if (mode.equals("RTA") || mode.equals("IGT")) {
                            getConfig().set("timer.mode", mode);
                            saveConfig();
                            timerMode = mode;
                            sender.sendMessage(getMsg("timer-mode-set").replace("{v1}", String.valueOf(mode)));
                        }
                        return true;
                    } else if (sub.equals("scope")) {
                        if (args.length < 3) return true;
                        String scope = args[2].toUpperCase();
                        if (scope.equals("GLOBAL") || scope.equals("INDIVIDUAL")) {
                            getConfig().set("timer.scope", scope);
                            saveConfig();
                            timerScope = scope;
                            sender.sendMessage(getMsg("timer-scope-set").replace("{v1}", String.valueOf(scope)));
                        }
                        return true;
                    } else if (sub.equals("goal")) {
                        if (args.length < 3) return true;
                        String goalType = args[2].toUpperCase();

                        if (goalType.equals("NONE")) {
                            getConfig().set("timer.goal.type", "NONE");
                            getConfig().set("timer.goal.value", "");
                            saveConfig();
                            timerGoalType = "NONE";
                            timerGoalValue = "";
                            sender.sendMessage(getMsg("timer_goal_removed_it"));
                            return true;
                        }

                        if (args.length < 4) {
                            sender.sendMessage(getMsg("provide_a_value_for"));
                            return true;
                        }

                        String goalValue = args[3];

                        if (goalType.equals("ENTITY")) {
                            goalValue = goalValue.toLowerCase();
                            if (!goalValue.contains(":")) goalValue = "minecraft:" + goalValue;

                            try {
                                NamespacedKey key = NamespacedKey.fromString(goalValue);
                                EntityType t = Registry.ENTITY_TYPE.get(key);
                                if (t == null || !t.isAlive()) {
                                    sender.sendMessage(getMsg("invalid-entity").replace("{v1}", String.valueOf(args[3])));
                                    return true;
                                }
                            } catch (Exception e) {
                                sender.sendMessage(getMsg("invalid_entity_format"));
                                return true;
                            }
                        } else if (goalType.equals("ADVANCEMENT")) {
                            goalValue = goalValue.toLowerCase();
                            if (!goalValue.contains(":")) goalValue = "minecraft:" + goalValue;

                            try {
                                NamespacedKey key = NamespacedKey.fromString(goalValue);
                                if (Bukkit.getAdvancement(key) == null) {
                                    sender.sendMessage(getMsg("invalid-advancement").replace("{v1}", String.valueOf(args[3])));
                                    return true;
                                }
                            } catch (Exception e) {
                                sender.sendMessage(getMsg("invalid_advancement_format"));
                                return true;
                            }
                        } else if (goalType.equals("PORTAL")) {
                            goalValue = goalValue.toUpperCase();
                            if (!Arrays.asList("NETHER", "END", "OVERWORLD", "ANY").contains(goalValue)) {
                                sender.sendMessage(getMsg("invalid_portal_use_nether"));
                                return true;
                            }
                        } else if (goalType.equals("BLOCK")) {
                            goalValue = goalValue.toLowerCase();
                            if (!goalValue.contains(":")) goalValue = "minecraft:" + goalValue;
                            try {
                                Material mat = Material.matchMaterial(goalValue);
                                if (mat == null || !mat.isBlock()) {
                                    sender.sendMessage(getMsg("invalid-block").replace("{v1}", String.valueOf(args[3])));
                                    return true;
                                }
                            } catch (Exception e) {
                                sender.sendMessage(getMsg("invalid_block_format"));
                                return true;
                            }
                        } else if (goalType.equals("ITEM")) {
                            goalValue = goalValue.toLowerCase();
                            if (!goalValue.contains(":")) goalValue = "minecraft:" + goalValue;
                            try {
                                Material mat = Material.matchMaterial(goalValue);
                                if (mat == null || !mat.isItem()) {
                                    sender.sendMessage(getMsg("invalid-item").replace("{v1}", String.valueOf(args[3])));
                                    return true;
                                }
                            } catch (Exception e) {
                                sender.sendMessage(getMsg("invalid_item_format"));
                                return true;
                            }
                        }

                        getConfig().set("timer.goal.type", goalType);
                        getConfig().set("timer.goal.value", goalValue);
                        saveConfig();
                        timerGoalType = goalType;
                        timerGoalValue = goalValue;
                        sender.sendMessage(getMsg("timer-goal-set").replace("{v1}", String.valueOf(goalType)).replace("{v2}", String.valueOf(goalValue)));
                        return true;
                    }
                }
                case "scoreboard" -> {
                    if (args.length >= 2 && args[1].equalsIgnoreCase("reset")) {
                        if (hasPerm(sender, "worldreset.scoreboard.admin")) return noPerm(sender, "worldreset.scoreboard.admin");
                        
                        if (args.length >= 3) {
                            String targetName = args[2];
                            UUID targetUUID = null;
                            
                            Player targetPlayer = Bukkit.getPlayer(targetName);
                            if (targetPlayer != null) {
                                targetUUID = targetPlayer.getUniqueId();
                            } else {
                                if (recordsConfig.contains("players")) {
                                    for (String key : recordsConfig.getConfigurationSection("players").getKeys(false)) {
                                        if (targetName.equalsIgnoreCase(recordsConfig.getString("players." + key + ".name"))) {
                                            targetUUID = UUID.fromString(key);
                                            break;
                                        }
                                    }
                                }
                            }
                            
                            if (targetUUID == null) {
                                sender.sendMessage(getMsg("scoreboard_reset_offline").replace("{player}", targetName));
                                return true;
                            }
                            
                            recordsConfig.set("players." + targetUUID, null);
                            saveRecordsFile(); // Save to file immediately
                            
                            org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
                            sb.resetScores(targetName);
                            
                            sender.sendMessage(getMsg("scoreboard_reset_player").replace("{player}", targetName));
                        } else {
                            recordsConfig.set("players", null);
                            saveRecordsFile(); // Save to file immediately
                            
                            org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
                            for (String entry : sb.getEntries()) {
                                sb.resetScores(entry);
                            }
                            
                            sender.sendMessage(getMsg("scoreboard_reset_all"));
                        }
                        return true;
                    }

                    if (hasPerm(sender, "worldreset.scoreboard.use")) return noPerm(sender, "worldreset.scoreboard.use");

                    if (args.length == 2 && args[1].equalsIgnoreCase("status")) {
                        sender.sendMessage(getMsg(sender, "scoreboard_status").replace("{status}", clearScoreboardOnReset ? "§aON" : "§cOFF"));
                        return true;
                    }

                    boolean newState;
                    if (args.length < 2) {
                        newState = !clearScoreboardOnReset;
                    } else {
                        String sub = args[1].toLowerCase();
                        if (isEnableAlias(sub)) {
                            newState = true;
                        } else if (isDisableAlias(sub)) {
                            newState = false;
                        } else {
                            sender.sendMessage(getMsg("cmd-unknown").replace("{v1}", String.valueOf(sub)));
                            return true;
                        }
                    }

                    clearScoreboardOnReset = newState;
                    getConfig().set("scoreboard.clear-on-reset", newState);
                    saveConfig();
                    
                    sender.sendMessage(newState ? getMsg("scoreboard_enabled") : getMsg("scoreboard_disabled"));
                    return true;
                }
                case "compass" -> {
                    if (hasPerm(sender, "worldreset.compass")) return noPerm(sender, "worldreset.compass");

                    boolean newState;
                    if (args.length < 2) {
                        // Toggle
                        newState = !compassEnabled;
                    } else {
                        String sub = args[1].toLowerCase();
                        if (isEnableAlias(sub)) {
                            newState = true;
                        } else if (isDisableAlias(sub)) {
                            newState = false;
                        } else {
                            sender.sendMessage(getMsg("usage_wr_compass_enabledisable"));
                            return true;
                        }
                    }

                    compassEnabled = newState;
                    getConfig().set("compass.enabled", newState);
                    saveConfig();
                    applyLocatorBarGamerule();
                    sender.sendMessage(newState ? (getMsg("locator_bar_enabled")) : (getMsg("locator_bar_disabled")));
                    return true;
                }
                case "templates" -> {
                    if (hasPerm(sender, "worldreset.templates")) return noPerm(sender, "worldreset.templates");

                    if (args.length < 2) {
                        // Toggle
                        boolean current = getConfig().getBoolean("template.enabled", false);
                        boolean newVal = !current;
                        getConfig().set("template.enabled", newVal);
                        saveConfig();
                        sender.sendMessage(newVal ? (getMsg("templates_enabled")) : (getMsg("templates_disabled")));
                        return true;
                    }

                    String sub = args[1].toLowerCase();
                    if (isEnableAlias(sub)) {
                        getConfig().set("template.enabled", true);
                        saveConfig();
                        sender.sendMessage(getMsg("templates_enabled_1"));
                    } else if (isDisableAlias(sub)) {
                        getConfig().set("template.enabled", false);
                        saveConfig();
                        sender.sendMessage(getMsg("templates_disabled_1"));
                    } else if (sub.equals("folder")) {
                        if (args.length < 3) {
                            String currentFolder = getConfig().getString("template.folder", "WorldReset_Templates");
                            sender.sendMessage((getMsg("current_templates_folder")) + currentFolder);
                        } else {
                            String newFolder = args[2];
                            getConfig().set("template.folder", newFolder);
                            saveConfig();
                            sender.sendMessage((getMsg("templates_folder_set_to")) + newFolder);
                        }
                    } else if (sub.equals("status")) {
                        boolean enabled = getConfig().getBoolean("template.enabled", false);
                        String folder = getConfig().getString("template.folder", "WorldReset_Templates");
                        File templatesDir = getTemplateFolder();
                        int worldCount = 0;
                        if (templatesDir.exists()) {
                            File[] dirs = templatesDir.listFiles(File::isDirectory);
                            if (dirs != null) {
                                for (File d : dirs) {
                                    if (new File(d, "level.dat").exists()) worldCount++;
                                }
                            }
                        }
                        sender.sendMessage(getMsgRaw(sender, "status_templates_header"));
                        sender.sendMessage(getMsgRaw(sender, "status_templates_enabled").replace("{status}", getYesNo(sender, enabled)));
                        sender.sendMessage(getMsgRaw(sender, "status_templates_folder").replace("{folder}", folder));
                        sender.sendMessage(getMsgRaw(sender, "status_templates_worlds").replace("{count}", String.valueOf(worldCount)));
                        sender.sendMessage(getMsgRaw(sender, "status_divider"));
                    } else {
                        sender.sendMessage(getMsg("usage_wr_templates_enabledisablefolderstatus"));
                    }
                    return true;
                }
                case "datapacks", "datapack" -> {
                    if (hasPerm(sender, "worldreset.datapacks")) return noPerm(sender, "worldreset.datapacks");

                    if (args.length < 2) {
                        boolean current = getConfig().getBoolean("datapacks.enabled", false);
                        boolean newVal = !current;
                        getConfig().set("datapacks.enabled", newVal);
                        saveConfig();
                        injectDatapacksToWorld(gameWorldName);
                        sender.sendMessage(newVal ? (getMsg("datapacks_enabled")) : (getMsg("datapacks_disabled")));
                        return true;
                    }

                    String sub = args[1].toLowerCase();
                    if (isEnableAlias(sub)) {
                        getConfig().set("datapacks.enabled", true);
                        saveConfig();
                        injectDatapacksToWorld(gameWorldName);
                        sender.sendMessage(getMsg("datapacks_enabled"));
                    } else if (isDisableAlias(sub)) {
                        getConfig().set("datapacks.enabled", false);
                        saveConfig();
                        injectDatapacksToWorld(gameWorldName);
                        sender.sendMessage(getMsg("datapacks_disabled"));
                    } else if (sub.equals("folder")) {
                        if (args.length < 3) {
                            String currentFolder = getConfig().getString("datapacks.folder", "WorldReset_Datapacks");
                            sender.sendMessage((getMsg("current_datapacks_folder")) + currentFolder);
                        } else {
                            String newFolder = args[2];
                            getConfig().set("datapacks.folder", newFolder);
                            saveConfig();
                            sender.sendMessage((getMsg("datapacks_folder_set_to")) + newFolder);
                        }
                    } else if (sub.equals("status")) {
                        boolean enabled = getConfig().getBoolean("datapacks.enabled", false);
                        String folder = getConfig().getString("datapacks.folder", "WorldReset_Datapacks");
                        List<File> list = getAvailableDatapacks();
                        sender.sendMessage(getMsgRaw(sender, "status_datapacks_header"));
                        sender.sendMessage(getMsgRaw(sender, "status_datapacks_enabled").replace("{status}", getYesNo(sender, enabled)));
                        sender.sendMessage(getMsgRaw(sender, "status_datapacks_folder").replace("{folder}", folder));
                        sender.sendMessage(getMsgRaw(sender, "status_datapacks_count").replace("{count}", String.valueOf(list.size())));
                        sender.sendMessage(getMsgRaw(sender, "status_divider"));
                    } else if (sub.equals("list")) {
                        List<File> list = getAvailableDatapacks();
                        sender.sendMessage(getMsgRaw(sender, "datapacks_list_header"));
                        if (list.isEmpty()) {
                            sender.sendMessage(getMsg("datapacks_none_found"));
                        } else {
                            for (File dp : list) {
                                sender.sendMessage("§8- §e" + dp.getName() + (dp.isDirectory() ? " §7(folder)" : " §7(.zip)"));
                            }
                        }
                        sender.sendMessage(getMsgRaw(sender, "status_divider"));
                    } else {
                        sender.sendMessage(getMsg("usage_wr_datapacks"));
                    }
                    return true;
                }
                case "damage", "damageindicator" -> {
                    if (hasPerm(sender, "worldreset.damage")) return noPerm(sender, "worldreset.damage");

                    if (args.length < 2) {
                        damageIndicatorEnabled = !damageIndicatorEnabled;
                        getConfig().set("damage-indicator.enabled", damageIndicatorEnabled);
                        saveConfig();
                        sender.sendMessage(damageIndicatorEnabled ? getMsg("damage_indicator_enabled") : getMsg("damage_indicator_disabled"));
                        return true;
                    }

                    String sub = args[1].toLowerCase();
                    if (isEnableAlias(sub)) {
                        damageIndicatorEnabled = true;
                        getConfig().set("damage-indicator.enabled", true);
                        saveConfig();
                        sender.sendMessage(getMsg("damage_indicator_enabled"));
                    } else if (isDisableAlias(sub)) {
                        damageIndicatorEnabled = false;
                        getConfig().set("damage-indicator.enabled", false);
                        saveConfig();
                        sender.sendMessage(getMsg("damage_indicator_disabled"));
                    } else if (sub.equals("duration") || sub.equals("time")) {
                        if (args.length < 3) {
                            sender.sendMessage(getMsg("status_damage_duration").replace("{duration}", String.valueOf(damageIndicatorDuration)));
                        } else {
                            try {
                                int sec = Integer.parseInt(args[2]);
                                if (sec < 1 || sec > 60) {
                                    sender.sendMessage("§cDuration must be between 1 and 60 seconds.");
                                    return true;
                                }
                                damageIndicatorDuration = sec;
                                getConfig().set("damage-indicator.duration", sec);
                                saveConfig();
                                sender.sendMessage(getMsg("damage_indicator_duration_set").replace("{v1}", String.valueOf(sec)));
                            } catch (NumberFormatException e) {
                                sender.sendMessage(getMsg("death-invalid-number"));
                            }
                        }
                    } else if (sub.equals("status")) {
                        sender.sendMessage(getMsgRaw(sender, "status_damage_header"));
                        sender.sendMessage(getMsgRaw(sender, "status_damage_enabled").replace("{status}", getYesNo(sender, damageIndicatorEnabled)));
                        sender.sendMessage(getMsgRaw(sender, "status_damage_duration").replace("{duration}", String.valueOf(damageIndicatorDuration)));
                        sender.sendMessage(getMsgRaw(sender, "status_divider"));
                    } else {
                        sender.sendMessage(getMsg("usage_wr_damage"));
                    }
                    return true;
                }
                case "autoreset" -> {
                    if (args.length >= 2) {
                        String sub = args[1].toLowerCase();
                        if (sub.equals("time") || sub.equals("loop")) {
                            if (hasPerm(sender, "worldreset.autoreset.config")) return noPerm(sender, "worldreset.autoreset.config");
                        } else {
                            if (hasPerm(sender, "worldreset.autoreset.use")) return noPerm(sender, "worldreset.autoreset.use");
                        }
                    } else {
                        if (hasPerm(sender, "worldreset.autoreset.use")) return noPerm(sender, "worldreset.autoreset.use");
                    }

                    if (args.length < 2) {
                        // Toggle autoreset
                        if (autoResetEnabled && !autoResetPaused) {
                            // Running → pause
                            autoResetPaused = true;
                            getConfig().set("autoreset.paused", true);
                            saveConfig();
                            sender.sendMessage(getMsg("autoreset_paused"));
                        } else if (autoResetEnabled && autoResetPaused) {
                            // Paused → resume
                            autoResetPaused = false;
                            getConfig().set("autoreset.paused", false);
                            saveConfig();
                            if (autoResetRemainingSeconds <= 0) autoResetRemainingSeconds = autoResetTotalSeconds;
                            startAutoResetTimer();
                            sender.sendMessage((getMsg("autoreset_resumed_time")) + formatAutoResetTime(autoResetRemainingSeconds));
                        } else {
                            // Disabled → enable and start
                            autoResetEnabled = true;
                            autoResetPaused = false;
                            getConfig().set("autoreset.enabled", true);
                            getConfig().set("autoreset.paused", false);
                            saveConfig();
                            autoResetRemainingSeconds = autoResetTotalSeconds;
                            startAutoResetTimer();
                            sender.sendMessage((getMsg("autoreset_started_time")) + formatAutoResetTime(autoResetRemainingSeconds));
                        }
                        syncAutoResetScoreboard();
                        return true;
                    }

                    String sub = args[1].toLowerCase();

                    switch (sub) {
                        case "status" -> {
                            String statusStr = !autoResetEnabled
                                    ? getMsgRaw(sender, "status_autoreset_disabled")
                                    : (autoResetPaused ? getMsgRaw(sender, "status_autoreset_paused") : getMsgRaw(sender, "status_autoreset_running"));
                            sender.sendMessage(getMsgRaw(sender, "status_autoreset_header"));
                            sender.sendMessage(getMsgRaw(sender, "status_autoreset_state").replace("{status}", statusStr));
                            sender.sendMessage(getMsgRaw(sender, "status_autoreset_time")
                                    .replace("{remaining}", formatAutoResetTime(autoResetRemainingSeconds))
                                    .replace("{total}", formatAutoResetTime(autoResetTotalSeconds)));
                            sender.sendMessage(getMsgRaw(sender, "status_autoreset_loop").replace("{status}", getYesNo(sender, autoResetLoop)));
                            sender.sendMessage(getMsgRaw(sender, "status_autoreset_actionbar").replace("{status}", getYesNo(sender, autoResetVisible)));
                            sender.sendMessage(getMsgRaw(sender, "status_divider"));
                        }
                        case "start" -> {
                            autoResetEnabled = true;
                            autoResetPaused = false;
                            getConfig().set("autoreset.enabled", true);
                            getConfig().set("autoreset.paused", false);
                            saveConfig();
                            if (autoResetRemainingSeconds <= 0) {
                                autoResetRemainingSeconds = autoResetTotalSeconds;
                            }
                            startAutoResetTimer();
                            sender.sendMessage((getMsg("autoreset_started_time_remaining")) + formatAutoResetTime(autoResetRemainingSeconds));
                            syncAutoResetScoreboard();
                        }
                        case "stop", "pause" -> {
                            autoResetPaused = true;
                            getConfig().set("autoreset.paused", true);
                            saveConfig();
                            sender.sendMessage((getMsg("autoreset_paused_time_remaining")) + formatAutoResetTime(autoResetRemainingSeconds));
                            syncAutoResetScoreboard();
                        }
                        case "disable" -> {
                            stopAutoResetTimer();
                            autoResetEnabled = false;
                            autoResetPaused = true;
                            autoResetRemainingSeconds = autoResetTotalSeconds;
                            getConfig().set("autoreset.enabled", false);
                            getConfig().set("autoreset.paused", true);
                            saveConfig();
                            sender.sendMessage(getMsg("autoreset_disabled_and_timer"));
                            syncAutoResetScoreboard();
                        }
                        case "loop" -> {
                            if (args.length < 3) {
                                autoResetLoop = !autoResetLoop;
                            } else {
                                autoResetLoop = isEnableAlias(args[2].toLowerCase());
                            }
                            getConfig().set("autoreset.loop", autoResetLoop);
                            saveConfig();
                            sender.sendMessage(getMsg(sender, "autoreset_loop") + (autoResetLoop ? getMsgRaw(sender, "enabled_3") : getMsgRaw(sender, "disabled_3")));
                        }
                        case "visible" -> {
                            if (args.length < 3) {
                                autoResetVisible = !autoResetVisible;
                            } else {
                                autoResetVisible = isEnableAlias(args[2].toLowerCase());
                            }
                            getConfig().set("autoreset.visible", autoResetVisible);
                            saveConfig();
                            sender.sendMessage(getMsg(sender, "autoreset_visibility") + (autoResetVisible ? getMsgRaw(sender, "visible_1") : getMsgRaw(sender, "hidden")));
                        }
                        case "time" -> {
                            if (args.length < 3) {
                                sender.sendMessage(getMsg("usage_wr_autoreset_time"));
                                return true;
                            }
                            long newTime = parseTimeToSeconds(args[2]);
                            autoResetTotalSeconds = newTime;
                            autoResetRemainingSeconds = newTime;
                            getConfig().set("autoreset.time", args[2]);
                            saveConfig();
                            sender.sendMessage((getMsg("autoreset_time_set_to")) + formatAutoResetTime(newTime));

                            // Restart the timer if it's running
                            if (autoResetEnabled && !autoResetPaused) {
                                startAutoResetTimer();
                            }
                            syncAutoResetScoreboard();
                        }
                        default -> {
                            sender.sendMessage(getMsg("usage_wr_autoreset_startstopdisableloopvisibletime"));
                        }
                    }
                    return true;
                }
                case "backup" -> {

                    // /wr backup — toggle
                    if (args.length == 1) {
                        if (hasPerm(sender, "worldreset.backup.create")) return noPerm(sender, "worldreset.backup.create");
                        boolean current = getConfig().getBoolean("backup.enabled", true);
                        boolean newVal = !current;
                        getConfig().set("backup.enabled", newVal);
                        saveConfig();
                        sender.sendMessage(newVal ? (getMsg("backups_enabled")) : (getMsg("backups_disabled")));
                        return true;
                    }

                    String sub = args[1].toLowerCase();

                    switch (sub) {
                        case "enable", "on", "true" -> {
                            if (hasPerm(sender, "worldreset.backup.create")) return noPerm(sender, "worldreset.backup.create");
                            getConfig().set("backup.enabled", true);
                            saveConfig();
                            sender.sendMessage(getMsg("backups_enabled_1"));
                        }
                        case "disable", "off", "false" -> {
                            if (hasPerm(sender, "worldreset.backup.create")) return noPerm(sender, "worldreset.backup.create");
                            getConfig().set("backup.enabled", false);
                            saveConfig();
                            sender.sendMessage(getMsg("backups_disabled_1"));
                        }
                        case "status" -> {
                            if (hasPerm(sender, "worldreset.backup.list")) return noPerm(sender, "worldreset.backup.list");
                            boolean enabled = getConfig().getBoolean("backup.enabled", true);
                            String limitStr = getConfig().getString("backup.limit", "all");
                            String folder = getConfig().getString("backup.folder", "WorldReset_BackUps");
                            File backupsDir = new File(getDataFolder().getParentFile().getParentFile(), folder);
                            int backupCount = 0;
                            long totalSize = 0;
                            if (backupsDir.exists()) {
                                File[] dirs = backupsDir.listFiles(File::isDirectory);
                                if (dirs != null) {
                                    backupCount = dirs.length;
                                    for (File dir : dirs) totalSize += getDirSize(dir);
                                }
                            }
                            sender.sendMessage("§8§m------§8[ §b§lWorldReset Backups §8]§m------");
                            sender.sendMessage("§7Enabled: " + (enabled ? "§aYes" : "§cNo"));
                            sender.sendMessage("§7Backup limit: §e" + limitStr);
                            sender.sendMessage("§7Existing backups: §f" + backupCount);
                            sender.sendMessage("§7Total size: §f" + formatFileSize(totalSize));
                            sender.sendMessage("§7Folder: §e" + folder);
                            sender.sendMessage("§8§m----------------------------");
                        }
                        case "list" -> {
                            if (hasPerm(sender, "worldreset.backup.list")) return noPerm(sender, "worldreset.backup.list");
                            String folder = getConfig().getString("backup.folder", "WorldReset_BackUps");
                            File backupsDir = new File(getDataFolder().getParentFile().getParentFile(), folder);
                            if (!backupsDir.exists() || backupsDir.listFiles(File::isDirectory) == null) {
                                sender.sendMessage(getMsg(sender, "no_backups_found"));
                                return true;
                            }
                            File[] dirs = backupsDir.listFiles(File::isDirectory);
                            if (dirs == null || dirs.length == 0) {
                                sender.sendMessage(getMsg(sender, "no_backups_found_1"));
                                return true;
                            }
                            Arrays.sort(dirs, Comparator.comparingLong(File::lastModified).reversed());

                            int perPage = 10;
                            int totalPages = (int) Math.ceil(dirs.length / (double) perPage);
                            int page = 1;
                            if (args.length >= 3) {
                                try { page = Integer.parseInt(args[2]); } catch (NumberFormatException ignored) {}
                            }
                            page = Math.max(1, Math.min(page, totalPages));
                            int start = (page - 1) * perPage;
                            int end = Math.min(start + perPage, dirs.length);

                            sender.sendMessage(getMsg(sender, "backups") + dirs.length + getMsgRaw(sender, "page") + page + "/" + totalPages + " §e---");
                            for (int i = start; i < end; i++) {
                                long size = getDirSize(dirs[i]);
                                sender.sendMessage("§7 " + (i + 1) + ". §f" + dirs[i].getName() + " §8(§7" + formatFileSize(size) + "§8)");
                            }
                            if (page < totalPages) {
                                sender.sendMessage(getMsg("backup-list-next").replace("{v1}", String.valueOf(page + 1)));
                            }
                        }
                        case "load" -> {
                            if (hasPerm(sender, "worldreset.backup.admin")) return noPerm(sender, "worldreset.backup.admin");
                            if (args.length < 3) {
                                sender.sendMessage(getMsg("usage_wr_backup_load"));
                                return true;
                            }
                            String folder = getConfig().getString("backup.folder", "WorldReset_BackUps");
                            File backupsDir = new File(getDataFolder().getParentFile().getParentFile(), folder);
                            File[] dirs = backupsDir.exists() ? backupsDir.listFiles(File::isDirectory) : null;
                            if (dirs == null || dirs.length == 0) {
                                sender.sendMessage(getMsg("no_backups_available"));
                                return true;
                            }
                            Arrays.sort(dirs, Comparator.comparingLong(File::lastModified).reversed());
                            try {
                                int index = Integer.parseInt(args[2]) - 1;
                                if (index < 0 || index >= dirs.length) {
                                    sender.sendMessage(getMsg("invalid-number-range").replace("{v1}", String.valueOf(dirs.length)));
                                    return true;
                                }
                                File selectedBackup = dirs[index];
                                sender.sendMessage((getMsg("loading_backup")) + selectedBackup.getName() + "§e...");

                                isResetting = true;
                                isBackupLoading = true;
                                isGameReady = false;

                                sendAllToLimboForReset();

                                new BukkitRunnable() {
                                    @Override
                                    public void run() {
                                        unloadGameWorlds();
                                        // Extra delay for Windows file lock release
                                        new BukkitRunnable() {
                                            @Override
                                            public void run() {
                                                deleteWorldFolder(gameWorldName);
                                                deleteWorldFolder(gameWorldName + "_nether");
                                                deleteWorldFolder(gameWorldName + "_the_end");
                                                resetAllPlayerDataAndProgress();

                                                // Full copy of backup (including playerdata, entities, etc.)
                                                File backupOverworld = new File(selectedBackup, gameWorldName);
                                                File backupNether = new File(selectedBackup, gameWorldName + "_nether");
                                                File backupEnd = new File(selectedBackup, gameWorldName + "_the_end");
                                                
                                                File backupPlayerData = new File(selectedBackup, "playerdata");
                                                File backupStats = new File(selectedBackup, "stats");
                                                File backupAdvancements = new File(selectedBackup, "advancements");
                                                File backupData = new File(selectedBackup, "data");

                                                getLogger().info("Backup load - copying from: " + selectedBackup.getAbsolutePath());
                                                getLogger().info("  Overworld exists: " + backupOverworld.exists());
                                                getLogger().info("  level.dat exists: " + new File(backupOverworld, "level.dat").exists());

                                                try {
                                                    if (backupOverworld.exists()) {
                                                        copyDirectory(backupOverworld.toPath(), new File(Bukkit.getWorldContainer(), gameWorldName).toPath());
                                                        // Remove uid.dat to prevent UUID conflicts
                                                        File uid = new File(Bukkit.getWorldContainer(), gameWorldName + "/uid.dat");
                                                        if (uid.exists()) uid.delete();
                                                    }
                                                    if (backupNether.exists()) {
                                                        copyDirectory(backupNether.toPath(), new File(Bukkit.getWorldContainer(), gameWorldName + "_nether").toPath());
                                                        File uid = new File(Bukkit.getWorldContainer(), gameWorldName + "_nether/uid.dat");
                                                        if (uid.exists()) uid.delete();
                                                    }
                                                    if (backupEnd.exists()) {
                                                        copyDirectory(backupEnd.toPath(), new File(Bukkit.getWorldContainer(), gameWorldName + "_the_end").toPath());
                                                        File uid = new File(Bukkit.getWorldContainer(), gameWorldName + "_the_end/uid.dat");
                                                        if (uid.exists()) uid.delete();
                                                    }

                                                    String mainWorldName = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
                                                    File mainWorldDir = new File(Bukkit.getWorldContainer(), mainWorldName);
                                                    if (backupPlayerData.exists()) {
                                                        File targetFolder = getPlayerDataFolder(mainWorldDir);
                                                        clearDirectoryContents(targetFolder);
                                                        copyDirectory(backupPlayerData.toPath(), targetFolder.toPath());
                                                    }
                                                    if (backupStats.exists()) {
                                                        File targetFolder = getStatsFolder(mainWorldDir);
                                                        clearDirectoryContents(targetFolder);
                                                        copyDirectory(backupStats.toPath(), targetFolder.toPath());
                                                    }
                                                    if (backupAdvancements.exists()) {
                                                        File targetFolder = getAdvancementsFolder(mainWorldDir);
                                                        clearDirectoryContents(targetFolder);
                                                        copyDirectory(backupAdvancements.toPath(), targetFolder.toPath());
                                                    }
                                                    if (backupData.exists()) {
                                                        clearDirectoryContents(new File(mainWorldDir, "data"));
                                                        copyDirectory(backupData.toPath(), new File(mainWorldDir, "data").toPath());
                                                    }
                                                } catch (IOException e) {
                                                    getLogger().severe("Failed to load backup: " + e.getMessage());
                                                }

                                                loadGameWorlds();
                                                applyLocatorBarGamerule();
                                                isGameReady = true;

                                                // Restore player states from backup
                                                World game = Bukkit.getWorld(gameWorldName);
                                                if (game != null) {
                                                    broadcastKey("backup_restored_success");
                                                    restorePlayerStates(selectedBackup);

                                                    // If no players.yml existed (old backup), just teleport to spawn
                                                    File playersFile = new File(selectedBackup, "players.yml");
                                                    if (!playersFile.exists()) {
                                                        for (Player p : Bukkit.getOnlinePlayers()) {
                                                            if (p.isDead()) p.spigot().respawn();
                                                            p.teleport(game.getSpawnLocation());
                                                            p.setGameMode(GameMode.SURVIVAL);
                                                        }
                                                    }
                                                }
                                                isBackupLoading = false;
                                                isResetting = false;
                                            }
                                        }.runTaskLater(Main.this, 40L);
                                    }
                                }.runTaskLater(Main.this, 20L);
                            } catch (NumberFormatException e) {
                                sender.sendMessage(getMsg("usage_wr_backup_load_1"));
                            }
                        }
                        case "clear" -> {
                            if (hasPerm(sender, "worldreset.backup.admin")) return noPerm(sender, "worldreset.backup.admin");
                            String folder = getConfig().getString("backup.folder", "WorldReset_BackUps");
                            File backupsDir = new File(getDataFolder().getParentFile().getParentFile(), folder);
                            File[] dirs = backupsDir.exists() ? backupsDir.listFiles(File::isDirectory) : null;
                            if (dirs == null || dirs.length == 0) {
                                sender.sendMessage(getMsg("no_backups_to_clear"));
                                return true;
                            }

                            if (args.length >= 3) {
                                // /wr backup clear <number> — delete N oldest
                                try {
                                    int count = Integer.parseInt(args[2]);
                                    if (count <= 0) {
                                        sender.sendMessage(getMsg("number_must_be_at"));
                                        return true;
                                    }
                                    Arrays.sort(dirs, Comparator.comparingLong(File::lastModified));
                                    int toDelete = Math.min(count, dirs.length);
                                    for (int i = 0; i < toDelete; i++) {
                                        deleteDirectoryRecursive(dirs[i]);
                                    }
                                    sender.sendMessage(getMsg("deleted-oldest").replace("{v1}", String.valueOf(toDelete)));
                                } catch (NumberFormatException e) {
                                    sender.sendMessage(getMsg("usage_wr_backup_clear"));
                                }
                            } else {
                                // /wr backup clear — delete all
                                int count = dirs.length;
                                for (File dir : dirs) {
                                    deleteDirectoryRecursive(dir);
                                }
                                sender.sendMessage(getMsg("deleted-all").replace("{v1}", String.valueOf(count)));
                            }
                        }
                        case "limit" -> {
                            if (hasPerm(sender, "worldreset.backup.admin")) return noPerm(sender, "worldreset.backup.admin");
                            if (args.length < 3) {
                                String limitStr = getConfig().getString("backup.limit", "all");
                                sender.sendMessage((getMsg("current_backup_limit")) + limitStr);
                                return true;
                            }
                            String value = args[2].toLowerCase();
                            if (value.equals("all")) {
                                getConfig().set("backup.limit", "all");
                                saveConfig();
                                sender.sendMessage(getMsg("backup_limit_set_to"));
                            } else {
                                try {
                                    int limit = Integer.parseInt(value);
                                    if (limit < 1) {
                                        sender.sendMessage(getMsg("limit_must_be_at"));
                                        return true;
                                    }
                                    getConfig().set("backup.limit", String.valueOf(limit));
                                    saveConfig();
                                    sender.sendMessage(getMsg("backup-limit-set").replace("{v1}", String.valueOf(limit)));
                                } catch (NumberFormatException e) {
                                    sender.sendMessage(getMsg("usage_wr_backup_limit"));
                                }
                            }
                        }
                        default -> {
                            // Try parsing as a number for quick limit set
                            try {
                                int limit = Integer.parseInt(sub);
                                if (limit < 1) {
                                    sender.sendMessage(getMsg("limit_must_be_at_1"));
                                    return true;
                                }
                                getConfig().set("backup.limit", String.valueOf(limit));
                                saveConfig();
                                sender.sendMessage(getMsg("backup-limit-set-basic").replace("{v1}", String.valueOf(limit)));
                            } catch (NumberFormatException e) {
                                sender.sendMessage(getMsg("usage_wr_backup_enabledisablestatuslimit"));
                            }
                        }
                    }
                    return true;
                }
            }

        }
        sendFullHelp(sender);
        return true;
        } finally {
            currentSender.remove();
        }
    }

    private boolean hasPerm(CommandSender s, String node) { return !s.hasPermission(node) && !s.hasPermission(node + ".*") && !s.hasPermission("worldreset.*") && !s.isOp(); }
    private boolean noPerm(CommandSender s, String node) { s.sendMessage(getMsg(s, "no-permission").replace("{permission}", node)); return true; }
    private boolean isEnableAlias(String s) { return s.equals("enable") || s.equals("on") || s.equals("true"); }
    private boolean isDisableAlias(String s) { return s.equals("disable") || s.equals("off") || s.equals("false"); }

    private long getDirSize(File dir) {
        long size = 0;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                size += f.isDirectory() ? getDirSize(f) : f.length();
            }
        }
        return size;
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private void sendFullHelp(CommandSender sender) {
        String lang = getSenderLang(sender);
        String helpWord = "pl".equals(lang) ? "Pomoc" : ("de".equals(lang) ? "Hilfe" : "Help");
        sender.sendMessage("§8§m------§8[ §b§lWorldReset " + helpWord + " §8]§m------");

        if (sender.hasPermission("worldreset.start") || sender.hasPermission("worldreset.reset") || sender.hasPermission("worldreset.limbo.self") || sender.hasPermission("worldreset.limbo.others") || sender.hasPermission("worldreset.limbo.all") || sender.hasPermission("worldreset.death")) {
            sender.sendMessage(getMsgRaw(sender, "game"));
            if (sender.hasPermission("worldreset.start")) sender.sendMessage(getMsgRaw(sender, "wr_start_desc"));
            if (sender.hasPermission("worldreset.reset")) sender.sendMessage(getMsgRaw(sender, "wr_reset_seconds_reset"));
            if (sender.hasPermission("worldreset.limbo.self")) sender.sendMessage(getMsgRaw(sender, "wr_limbo_desc"));
            if (sender.hasPermission("worldreset.limbo.others")) sender.sendMessage(getMsgRaw(sender, "wr_limbo_target_desc"));
            if (sender.hasPermission("worldreset.limbo.all")) sender.sendMessage(getMsgRaw(sender, "wr_limboall_desc"));
            if (sender.hasPermission("worldreset.death")) sender.sendMessage(getMsgRaw(sender, "wr_death_toggle_resetondeath"));
            sender.sendMessage("");
        }
        if (sender.hasPermission("worldreset.timer.use") || sender.hasPermission("worldreset.timer.config") || sender.hasPermission("worldreset.autoreset.use") || sender.hasPermission("worldreset.autoreset.config")) {
            sender.sendMessage(getMsgRaw(sender, "timer_autoreset"));
            if (sender.hasPermission("worldreset.timer.use") || sender.hasPermission("worldreset.timer.config")) sender.sendMessage(getMsgRaw(sender, "wr_timer_action_speedrun"));
            if (sender.hasPermission("worldreset.autoreset.use") || sender.hasPermission("worldreset.autoreset.config")) sender.sendMessage(getMsgRaw(sender, "wr_autoreset_action_scheduled"));
            sender.sendMessage("");
        }
        if (sender.hasPermission("worldreset.filter.use") || sender.hasPermission("worldreset.filter.config") || sender.hasPermission("worldreset.seed.use") || sender.hasPermission("worldreset.seed.config") || sender.hasPermission("worldreset.templates") || sender.hasPermission("worldreset.datapacks") || sender.hasPermission("worldreset.compass") || sender.hasPermission("worldreset.give") || sender.hasPermission("worldreset.scoreboard.use")) {
            sender.sendMessage(getMsgRaw(sender, "world"));
            if (sender.hasPermission("worldreset.filter.use") || sender.hasPermission("worldreset.filter.config")) sender.sendMessage(getMsgRaw(sender, "wr_filter_type_name"));
            if (sender.hasPermission("worldreset.seed.use") || sender.hasPermission("worldreset.seed.config")) sender.sendMessage(getMsgRaw(sender, "wr_seed_value_fixedrandom"));
            if (sender.hasPermission("worldreset.templates")) sender.sendMessage(getMsgRaw(sender, "wr_templates_action_world"));
            if (sender.hasPermission("worldreset.datapacks")) sender.sendMessage(getMsgRaw(sender, "wr_datapacks_action_desc"));
            if (sender.hasPermission("worldreset.compass")) sender.sendMessage(getMsgRaw(sender, "wr_compass_enabledisable_locator"));
            if (sender.hasPermission("worldreset.give")) sender.sendMessage(getMsgRaw(sender, "wr_give_boatwood_auto"));
            if (sender.hasPermission("worldreset.scoreboard.use")) sender.sendMessage(getMsgRaw(sender, "wr_scoreboard"));
            sender.sendMessage("");
        }

        sender.sendMessage(getMsgRaw(sender, "system"));
        sender.sendMessage(getMsgRaw(sender, "wr_language_player_desc"));
        sender.sendMessage(getMsgRaw(sender, "wr_silent_player_desc"));
        if (sender.hasPermission("worldreset.language.all") || sender.isOp()) sender.sendMessage(getMsgRaw(sender, "wr_language_all_desc"));
        if (sender.hasPermission("worldreset.silent.all") || sender.isOp()) sender.sendMessage(getMsgRaw(sender, "wr_silent_all_desc"));
        if (sender.hasPermission("worldreset.backup.list") || sender.hasPermission("worldreset.backup.create") || sender.hasPermission("worldreset.backup.admin")) sender.sendMessage(getMsgRaw(sender, "wr_backup_action_backup"));
        if (sender.hasPermission("worldreset.config.reload")) sender.sendMessage(getMsgRaw(sender, "wr_reload_reload_config"));

        sender.sendMessage("§8§m----------------------------");
    }

    private String getHelpTopicTitle(String topic, String lang) {
        boolean isPl = "pl".equals(lang);
        boolean isDe = "de".equals(lang);
        return switch (topic.toLowerCase()) {
            case "start", "begin" -> "Start";
            case "reset" -> "Reset";
            case "limbo" -> "Limbo";
            case "limboall", "limboALL" -> isPl ? "Limbo Wszyscy" : (isDe ? "Limbo Alle" : "Limbo All");
            case "death" -> isPl ? "Śmierć" : (isDe ? "Tod" : "Death");
            case "scoreboard", "sb" -> "Scoreboard";
            case "timer" -> "Timer";
            case "autoreset" -> "AutoReset";
            case "filter" -> isPl ? "Filtry" : (isDe ? "Filter" : "Filters");
            case "seed" -> "Seed";
            case "give" -> "Give";
            case "templates", "template" -> isPl ? "Szablony" : (isDe ? "Vorlagen" : "Templates");
            case "datapacks", "datapack" -> isPl ? "Datapacki" : (isDe ? "Datapacks" : "Datapacks");
            case "damage", "damageindicator" -> isPl ? "Wskaźnik Obrażeń" : (isDe ? "Schadensanzeige" : "Damage Indicator");
            case "compass" -> isPl ? "Kompas" : (isDe ? "Kompass" : "Compass");
            case "language", "lang" -> isPl ? "Język" : (isDe ? "Sprache" : "Language");
            case "languageall", "languageALL", "langall" -> isPl ? "Język Serwera" : (isDe ? "Serversprache" : "Server Language");
            case "silent" -> "Silent";
            case "silentall", "silentALL" -> isPl ? "Silent Serwera" : (isDe ? "Server-Stummschaltung" : "Server Silent");
            case "backup" -> "Backup";
            default -> topic.substring(0, 1).toUpperCase() + topic.substring(1).toLowerCase();
        };
    }

    private String getHelpForCommand(CommandSender sender, String cmd) {
        boolean isPl = "pl".equals(getSenderLang(sender));
        boolean isDe = "de".equals(getSenderLang(sender));
        return switch (cmd.toLowerCase()) {
            case "start", "begin" -> isPl
                    ? "§e/wr start §8- §7Rozpocznij grę dla graczy w Limbo"
                    : (isDe
                    ? "§e/wr start §8- §7Starte das Spiel für wartende Spieler im Limbo"
                    : "§e/wr start §8- §7Start game for players waiting in Limbo");
            case "reset" -> isPl
                    ? "§e/wr reset §6[§edelay-in§6] §6[§edelay-out§6] §8- §7Zresetuj świat.\n§7  delay-in: odliczanie przed resetem. delay-out: odliczanie w limbo przed startem."
                    : (isDe
                    ? "§e/wr reset §6[§edelay-in§6] §6[§edelay-out§6] §8- §7Setze die Spielwelt zurück.\n§7  delay-in: Countdown vor dem Reset. delay-out: Countdown im Limbo vor Spielstart."
                    : "§e/wr reset §6[§edelay-in§6] §6[§edelay-out§6] §8- §7Reset the world.\n§7  delay-in: countdown before reset. delay-out: countdown in limbo before game starts.");
            case "limbo" -> isPl
                    ? "§e/wr limbo §6[§esekundy§6] §8- §7Przenieś siebie do/z Limbo\n§e/wr limbo §6<§egracz§6> §6[§esekundy§6] §8- §7Przenieś wybranego gracza"
                    : (isDe
                    ? "§e/wr limbo §6[§eSekunden§6] §8- §7Dich selbst ins/aus dem Limbo bewegen\n§e/wr limbo §6<§eSpieler§6> §6[§eSekunden§6] §8- §7Bestimmten Spieler bewegen"
                    : "§e/wr limbo §6[§eseconds§6] §8- §7Toggle yourself to/from Limbo\n§e/wr limbo §6<§eplayer§6> §6[§eseconds§6] §8- §7Toggle specific player");
            case "limboall", "limboALL" -> isPl
                    ? "§e/wr limboall §6[§esekundy§6] §8- §7Przenieś wszystkich graczy do Limbo (wyłącznik)\n§e/wr limboall delay §6<§ein§6> §6<§eout§6> §8- §7Ustaw automatyczne opóźnienia\n§e/wr limboall newplayers §6[§eon/off§6] §8- §7Nowi gracze do Limbo w trakcie gry\n§e/wr limboall startup §6[§eon/off§6] §8- §7Start serwera w trybie Limbo\n§e/wr limboall status §8- §7Sprawdź stan konfiguracji Limbo"
                    : (isDe
                    ? "§e/wr limboall §6[§eSekunden§6] §8- §7Alle Spieler ins Limbo versetzen\n§e/wr limboall delay §6<§ein§6> §6<§eout§6> §8- §7Automatische Verzögerungen einstellen\n§e/wr limboall newplayers §6[§eon/off§6] §8- §7Neue Spieler während des Spiels ins Limbo\n§e/wr limboall startup §6[§eon/off§6] §8- §7Serverstart im Limbo-Modus\n§e/wr limboall status §8- §7Limbo-Einstellungen prüfen"
                    : "§e/wr limboall §6[§eseconds§6] §8- §7Send all players to Limbo\n§e/wr limboall delay §6<§ein§6> §6<§eout§6> §8- §7Set automatic delays\n§e/wr limboall newplayers §6[§eon/off§6] §8- §7Send new players to Limbo during game\n§e/wr limboall startup §6[§eon/off§6] §8- §7Start server in Limbo mode\n§e/wr limboall status §8- §7Check Limbo settings status");
            case "death" -> isPl
                    ? "§e/wr death §6[§eon/off§6] §8- §7Przełącz reset po śmierci.\n§e/wr death §6<§elimit§6> §8- §7Ustaw dokładny limit żyć."
                    : (isDe
                    ? "§e/wr death §6[§eon/off§6] §8- §7Reset-bei-Tod Modus umschalten.\n§e/wr death §6<§eLimit§6> §8- §7Todeslimit festlegen."
                    : "§e/wr death §6[§eon/off§6] §8- §7Toggle Reset-on-Death mode.\n§e/wr death §6<§elimit§6> §8- §7Set specific deaths limit.");
            case "scoreboard", "sb" -> isPl
                    ? "§e/wr scoreboard §6[§eon/off§6] §8- §7Czyść cele wr_ przy resecie.\n§e/wr scoreboard status §8- §7Sprawdź stan czyszczenia."
                    : (isDe
                    ? "§e/wr scoreboard §6[§eon/off§6] §8- §7Scoreboard-Ziele beim Reset leeren.\n§e/wr scoreboard status §8- §7Löschstatus prüfen."
                    : "§e/wr scoreboard §6[§eon/off§6] §8- §7Clear wr_ objectives on reset.\n§e/wr scoreboard status §8- §7Check clear status.");
            case "timer" -> isPl
                    ? "§e/wr timer §6<§estart§6|§epause§6|§ereset§6> §8- §7Steruj stoperem\n§e/wr timer §6<§eenable§6|§edisable§6> §8- §7Włącz/wyłącz system\n§e/wr timer mode §6<§eRTA§6|§eIGT§6> §8- §7Tryb liczenia\n§e/wr timer scope §6<§eGLOBAL§6|§eINDIVIDUAL§6> §8- §7Zasięg\n§e/wr timer goal §6<§etyp§6> §6<§ewartość§6> §8- §7Ustaw cel"
                    : (isDe
                    ? "§e/wr timer §6<§estart§6|§epause§6|§ereset§6> §8- §7Stoppuhr steuern\n§e/wr timer §6<§eenable§6|§edisable§6> §8- §7System ein-/ausschalten\n§e/wr timer mode §6<§eRTA§6|§eIGT§6> §8- §7Zählmodus einstellen\n§e/wr timer scope §6<§eGLOBAL§6|§eINDIVIDUAL§6> §8- §7Geltungsbereich einstellen\n§e/wr timer goal §6<§eTyp§6> §6<§eWert§6> §8- §7Ziel-Trigger festlegen"
                    : "§e/wr timer §6<§estart§6|§epause§6|§ereset§6> §8- §7Control stopwatch\n§e/wr timer §6<§eenable§6|§edisable§6> §8- §7Turn system on/off\n§e/wr timer mode §6<§eRTA§6|§eIGT§6> §8- §7Set counting mode\n§e/wr timer scope §6<§eGLOBAL§6|§eINDIVIDUAL§6> §8- §7Set scope\n§e/wr timer goal §6<§etype§6> §6<§evalue§6> §8- §7Set goal trigger");
            case "autoreset" -> isPl
                    ? "§e/wr autoreset §8- §7Pokaż status\n§e/wr autoreset §6<§estart§6|§estop§6|§edisable§6> §8- §7Steruj odliczaniem\n§e/wr autoreset time §6<§ewartość§6> §8- §7Ustaw interwał §6(§e30s§6, §e5m§6, §e1h§6)\n§e/wr autoreset loop §6[§eenable§6|§edisable§6] §8- §7Pętla\n§e/wr autoreset visible §6[§eenable§6|§edisable§6] §8- §7Widoczność HUD"
                    : (isDe
                    ? "§e/wr autoreset §8- §7Status anzeigen\n§e/wr autoreset §6<§estart§6|§estop§6|§edisable§6> §8- §7Countdown steuern\n§e/wr autoreset time §6<§eWert§6> §8- §7Intervall festlegen §6(§e30s§6, §e5m§6, §e1h§6)\n§e/wr autoreset loop §6[§eenable§6|§edisable§6] §8- §7Schleife umschalten\n§e/wr autoreset visible §6[§eenable§6|§edisable§6] §8- §7HUD-Anzeige umschalten"
                    : "§e/wr autoreset §8- §7Show status\n§e/wr autoreset §6<§estart§6|§estop§6|§edisable§6> §8- §7Control countdown\n§e/wr autoreset time §6<§evalue§6> §8- §7Set interval §6(§e30s§6, §e5m§6, §e1h§6)\n§e/wr autoreset loop §6[§eenable§6|§edisable§6] §8- §7Toggle loop\n§e/wr autoreset visible §6[§eenable§6|§edisable§6] §8- §7Toggle HUD");
            case "filter" -> isPl
                    ? "§e/wr filter §8- §7Przełącz filtry (włącz/wyłącz)\n§e/wr filter §6<§eenable§6|§edisable§6> §8- §7Włącz/wyłącz filtry\n§e/wr filter status §8- §7Pokaż status filtrów\n§e/wr filter structure §6<§enazwa§6> §8- §7Filtr struktury\n§e/wr filter biome §6<§egrupa/nazwa§6> §6[§ekonkretny_biom§6] §8- §7Filtr biomu\n§e/wr filter attempts §6<§eliczba§6> §8- §7Ilość prób szukania\n§e/wr filter clear §8- §7Wyczyść filtry i seed"
                    : (isDe
                    ? "§e/wr filter §8- §7Filter umschalten (ein/aus)\n§e/wr filter §6<§eenable§6|§edisable§6> §8- §7Filter aktivieren/deaktivieren\n§e/wr filter status §8- §7Filter-Status anzeigen\n§e/wr filter structure §6<§eName§6> §8- §7Zielstruktur festlegen\n§e/wr filter biome §6<§eGruppe/Name§6> §6[§ekonkretes_Biom§6] §8- §7Zielbiom festlegen\n§e/wr filter attempts §6<§eZahl§6> §8- §7Max. Suchversuche festlegen\n§e/wr filter clear §8- §7Filter & Seed löschen"
                    : "§e/wr filter §8- §7Toggle filters (enable/disable)\n§e/wr filter §6<§eenable§6|§edisable§6> §8- §7Enable/disable filters\n§e/wr filter status §8- §7Show filter status\n§e/wr filter structure §6<§ename§6> §8- §7Set structure filter\n§e/wr filter biome §6<§egroup/name§6> §6[§especific_biome§6] §8- §7Set biome filter\n§e/wr filter attempts §6<§enumber§6> §8- §7Search attempts count\n§e/wr filter clear §8- §7Clear all filters & seed");
            case "seed" -> isPl
                    ? "§e/wr seed §8- §7Przełącz stały/losowy seed\n§e/wr seed §6<§eenable§6|§edisable§6> §8- §7Włącz/wyłącz stały seed\n§e/wr seed §6<§ewartość§6> §8- §7Ustaw seed\n§e/wr seed status §8- §7Pokaż status\n§e/wr seed copy §8- §7Kopiuj aktualny seed\n§e/wr seed clear §8- §7Wyczyść i ustaw losowy"
                    : (isDe
                    ? "§e/wr seed §8- §7Festen/zufälligen Seed umschalten\n§e/wr seed §6<§eenable§6|§edisable§6> §8- §7Festen Seed aktivieren/deaktivieren\n§e/wr seed §6<§eWert§6> §8- §7Seed-Wert festlegen\n§e/wr seed status §8- §7Status anzeigen\n§e/wr seed copy §8- §7Aktuellen Welt-Seed kopieren\n§e/wr seed clear §8- §7Löschen und auf zufällig setzen"
                    : "§e/wr seed §8- §7Toggle fixed/random seed\n§e/wr seed §6<§eenable§6|§edisable§6> §8- §7Enable/disable fixed seed\n§e/wr seed §6<§evalue§6> §8- §7Set seed value\n§e/wr seed status §8- §7Show status\n§e/wr seed copy §8- §7Copy current world seed\n§e/wr seed clear §8- §7Clear and set random");
            case "give" -> isPl
                    ? "§e/wr give boat §6<§eenable§6|§edisable§6> §8- §7Łódka przy spawnie na wodzie\n§e/wr give wood §6<§eilość§6|§eenable§6|§edisable§6> §8- §7Drewno przy spawnie podziemnym (0=wyłącz)"
                    : (isDe
                    ? "§e/wr give boat §6<§eenable§6|§edisable§6> §8- §7Boot bei Wasser-Spawn\n§e/wr give wood §6<§eMenge§6|§eenable§6|§edisable§6> §8- §7Holz bei unterirdischem Spawn (0=deaktiviert)"
                    : "§e/wr give boat §6<§eenable§6|§edisable§6> §8- §7Boat on water spawn\n§e/wr give wood §6<§eamount§6|§eenable§6|§edisable§6> §8- §7Wood on underground spawn (0=disable)");
            case "templates", "template" -> isPl
                    ? "§e/wr templates §6<§eenable§6|§edisable§6> §8- §7Przełącz szablony\n§e/wr templates folder §6[§eścieżka§6] §8- §7Podgląd/zmiana folderu\n§e/wr templates status §8- §7Info o szablonach"
                    : (isDe
                    ? "§e/wr templates §6<§eenable§6|§edisable§6> §8- §7Vorlagen umschalten\n§e/wr templates folder §6[§ePfad§6] §8- §7Ordner anzeigen/ändern\n§e/wr templates status §8- §7Vorlagen-Info anzeigen"
                    : "§e/wr templates §6<§eenable§6|§edisable§6> §8- §7Toggle templates\n§e/wr templates folder §6[§epath§6] §8- §7View/set folder\n§e/wr templates status §8- §7Show template info");
            case "datapacks", "datapack" -> isPl
                    ? "§e/wr datapacks §6<§eenable§6|§edisable§6> §8- §7Przełącz wstrzykiwanie datapacków\n§e/wr datapacks folder §6[§eścieżka§6] §8- §7Podgląd/zmiana folderu\n§e/wr datapacks status §8- §7Info o datapackach\n§e/wr datapacks list §8- §7Lista wykrytych datapacków"
                    : (isDe
                    ? "§e/wr datapacks §6<§eenable§6|§edisable§6> §8- §7Datapack-Einfügung umschalten\n§e/wr datapacks folder §6[§ePfad§6] §8- §7Ordner anzeigen/ändern\n§e/wr datapacks status §8- §7Datapack-Info anzeigen\n§e/wr datapacks list §8- §7Liste der erkannten Datapacks"
                    : "§e/wr datapacks §6<§eenable§6|§edisable§6> §8- §7Toggle datapack injection\n§e/wr datapacks folder §6[§epath§6] §8- §7View/set folder\n§e/wr datapacks status §8- §7Show datapack info\n§e/wr datapacks list §8- §7List detected datapacks");
            case "damage", "damageindicator" -> isPl
                    ? "§e/wr damage §6<§eenable§6|§edisable§6> §8- §7Przełącz wskaźnik obrażeń na Action Bar\n§e/wr damage duration §6<§esekundy§6> §8- §7Ustaw czas wyświetlania (1-60s)\n§e/wr damage status §8- §7Pokaż status wskaźnika obrażeń"
                    : (isDe
                    ? "§e/wr damage §6<§eenable§6|§edisable§6> §8- §7Schadensanzeige in der Action Bar umschalten\n§e/wr damage duration §6<§eSekunden§6> §8- §7Anzeigedauer festlegen (1-60s)\n§e/wr damage status §8- §7Status der Schadensanzeige anzeigen"
                    : "§e/wr damage §6<§eenable§6|§edisable§6> §8- §7Toggle Action Bar damage indicator\n§e/wr damage duration §6<§eseconds§6> §8- §7Set display duration (1-60s)\n§e/wr damage status §8- §7Show damage indicator status");
            case "compass" -> isPl
                    ? "§e/wr compass §6<§eenable§6|§edisable§6> §8- §7Przełącz Locator Bar"
                    : (isDe
                    ? "§e/wr compass §6<§eenable§6|§edisable§6> §8- §7Ortungsleiste umschalten"
                    : "§e/wr compass §6<§eenable§6|§edisable§6> §8- §7Toggle Locator Bar");
            case "language", "lang" -> isPl
                    ? "§e/wr language §6[§een|de|pl§6] §8- §7Zmień swój język komunikatów (skrót: /wr lang)\n§e/wr languageall §6[§een|de|pl§6] §8- §7Zmień domyślny język serwera (administrator)"
                    : (isDe
                    ? "§e/wr language §6[§een|de|pl§6] §8- §7Eigene Sprache ändern (Alias: /wr lang)\n§e/wr languageall §6[§een|de|pl§6] §8- §7Standard-Serversprache ändern (Administrator)"
                    : "§e/wr language §6[§een|de|pl§6] §8- §7Change your personal language (alias: /wr lang)\n§e/wr languageall §6[§een|de|pl§6] §8- §7Change server default language (admin)");
            case "languageall", "languageALL", "langall" -> isPl
                    ? "§e/wr languageall §6[§een|de|pl§6] §8- §7Zmień domyślny język serwera"
                    : (isDe
                    ? "§e/wr languageall §6[§een|de|pl§6] §8- §7Standard-Serversprache ändern"
                    : "§e/wr languageall §6[§een|de|pl§6] §8- §7Change server default language");
            case "silent" -> isPl
                    ? "§e/wr silent §6[§eon/off§6] §8- §7Przełącz wyciszenie ogłoszeń dla siebie\n§e/wr silent status §8- §7Sprawdź stan wyciszenia\n§e/wr silentall §6[§eon/off§6] §8- §7Przełącz ogłoszenia na całym serwerze (administrator)"
                    : (isDe
                    ? "§e/wr silent §6[§eon/off§6] §8- §7Reset-Nachrichten für dich stummschalten\n§e/wr silent status §8- §7Eigenen Stumm-Status prüfen\n§e/wr silentall §6[§eon/off§6] §8- §7Globale Server-Nachrichten umschalten (Administrator)"
                    : "§e/wr silent §6[§eon/off§6] §8- §7Toggle reset broadcasts for yourself\n§e/wr silent status §8- §7Check your silent status\n§e/wr silentall §6[§eon/off§6] §8- §7Toggle server-wide broadcasts (admin)");
            case "silentall", "silentALL" -> isPl
                    ? "§e/wr silentall §6[§eon/off§6] §8- §7Przełącz ogłoszenia na całym serwerze\n§e/wr silentall status §8- §7Sprawdź stan ogłoszeń serwera"
                    : (isDe
                    ? "§e/wr silentall §6[§eon/off§6] §8- §7Globale Server-Nachrichten umschalten\n§e/wr silentall status §8- §7Server-Nachrichtenstatus prüfen"
                    : "§e/wr silentall §6[§eon/off§6] §8- §7Toggle server-wide broadcast messages\n§e/wr silentall status §8- §7Check server broadcast status");
            case "backup" -> isPl
                    ? "§e/wr backup §6<§eenable§6|§edisable§6> §8- §7Przełącz kopie zapasowe\n§e/wr backup status §8- §7Status (limit, liczba, rozmiar)\n§e/wr backup list §8- §7Lista kopii zapasowych\n§e/wr backup load §6<§enumer§6> §8- §7Wczytaj kopię\n§e/wr backup clear §6[§eilość§6] §8- §7Usuń kopie (najstarsze)\n§e/wr backup limit §6<§eliczba§6|§eall§6> §8- §7Ustaw limit"
                    : (isDe
                    ? "§e/wr backup §6<§eenable§6|§edisable§6> §8- §7Backups umschalten\n§e/wr backup status §8- §7Status (Limit, Anzahl, Größe)\n§e/wr backup list §8- §7Liste aller Backups\n§e/wr backup load §6<§eNummer§6> §8- §7Backup laden\n§e/wr backup clear §6[§eAnzahl§6] §8- §7Backups löschen (älteste zuerst)\n§e/wr backup limit §6<§eZahl§6|§eall§6> §8- §7Backup-Limit setzen"
                    : "§e/wr backup §6<§eenable§6|§edisable§6> §8- §7Toggle backups\n§e/wr backup status §8- §7Show info (limit, count, size)\n§e/wr backup list §8- §7List all backups\n§e/wr backup load §6<§enumber§6> §8- §7Load a backup\n§e/wr backup clear §6[§ecount§6] §8- §7Delete backups (oldest first)\n§e/wr backup limit §6<§enumber§6|§eall§6> §8- §7Set backup limit");
            case "reload" -> isPl
                    ? "§e/wr reload §8- §7Przeładuj konfigurację i pliki językowe"
                    : (isDe
                    ? "§e/wr reload §8- §7Konfiguration und Sprachdateien neu laden"
                    : "§e/wr reload §8- §7Reload config and language files");
            case "help", "?" -> isPl
                    ? "§e/wr help §6[§ekomenda§6] §8- §7Wyświetl pomoc (ogólną lub szczegółową dla komendy)"
                    : (isDe
                    ? "§e/wr help §6[§eBefehl§6] §8- §7Hilfe anzeigen (allgemein oder detailliert für einen Befehl)"
                    : "§e/wr help §6[§ecommand§6] §8- §7Show help (general or detailed for a command)");
            default -> null;
        };
    }

    // --- DYNAMIC TAB COMPLETION ---
    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        // ARGUMENT 1
        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();

            // Help, language, silent are always available to all players
            suggestions.add("help");
            suggestions.add("language");
            suggestions.add("silent");

            if (sender.hasPermission("worldreset.start"))
                suggestions.add("start");

            if (sender.hasPermission("worldreset.reset"))
                suggestions.add("reset");

            if (sender.hasPermission("worldreset.limbo.self") || sender.hasPermission("worldreset.limbo.others"))
                suggestions.add("limbo");

            if (sender.hasPermission("worldreset.limbo.all"))
                suggestions.add("limboall");

            if (sender.hasPermission("worldreset.seed.use") || sender.hasPermission("worldreset.seed.config"))
                suggestions.add("seed");

            if (sender.hasPermission("worldreset.language.all") || sender.isOp()) {
                suggestions.add("languageall");
            }

            if (sender.hasPermission("worldreset.silent.all") || sender.isOp())
                suggestions.add("silentall");

            if (sender.hasPermission("worldreset.death"))
                suggestions.add("death");

            if (sender.hasPermission("worldreset.filter.use") || sender.hasPermission("worldreset.filter.config"))
                suggestions.add("filter");

            if (sender.hasPermission("worldreset.timer.use") || sender.hasPermission("worldreset.timer.config"))
                suggestions.add("timer");

            if (sender.hasPermission("worldreset.compass"))
                suggestions.add("compass");

            if (sender.hasPermission("worldreset.scoreboard.use") || sender.hasPermission("worldreset.scoreboard.admin"))
                suggestions.add("scoreboard");

            if (sender.hasPermission("worldreset.templates"))
                suggestions.add("templates");

            if (sender.hasPermission("worldreset.datapacks"))
                suggestions.add("datapacks");

            if (sender.hasPermission("worldreset.damage"))
                suggestions.add("damage");

            if (sender.hasPermission("worldreset.autoreset.use") || sender.hasPermission("worldreset.autoreset.config"))
                suggestions.add("autoreset");

            if (sender.hasPermission("worldreset.backup.list") || sender.hasPermission("worldreset.backup.create") || sender.hasPermission("worldreset.backup.admin"))
                suggestions.add("backup");

            if (sender.hasPermission("worldreset.give"))
                suggestions.add("give");

            if (sender.hasPermission("worldreset.config.reload"))
                suggestions.add("reload");

            return StringUtil.copyPartialMatches(
                    args[0],
                    suggestions,
                    new ArrayList<>()
            );
        }


        // ARGUMENT 2
        if (args.length == 2) {

            // -------------------------
            // DEATH
            // -------------------------
            if (args[0].equalsIgnoreCase("death")) {
                if (!sender.hasPermission("worldreset.death"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("enable", "disable", "1", "3", "5"),
                        new ArrayList<>()
                );
            }


            // FILTER
            if (args[0].equalsIgnoreCase("filter")) {
                List<String> suggestions = new ArrayList<>();

                if (sender.hasPermission("worldreset.filter.use")) {
                    suggestions.addAll(Arrays.asList(
                            "enable",
                            "disable",
                            "status"
                    ));
                }

                if (sender.hasPermission("worldreset.filter.config")) {
                    suggestions.addAll(Arrays.asList(
                            "structure",
                            "biome",
                            "attempts",
                            "clear"
                    ));
                }

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // LANGUAGE & LANG
            if (args[0].equalsIgnoreCase("language") || args[0].equalsIgnoreCase("lang")) {
                if (!sender.hasPermission("worldreset.language"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("de", "en", "pl"),
                        new ArrayList<>()
                );
            }


            // TIMER
            if (args[0].equalsIgnoreCase("timer")) {
                List<String> suggestions = new ArrayList<>();

                if (sender.hasPermission("worldreset.timer.use")) {
                    suggestions.addAll(Arrays.asList(
                            "start",
                            "pause",
                            "reset",
                            "enable",
                            "disable"
                    ));
                }

                if (sender.hasPermission("worldreset.timer.config")) {
                    suggestions.addAll(Arrays.asList(
                            "mode",
                            "scope",
                            "goal"
                    ));
                }

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // COMPASS
            if (args[0].equalsIgnoreCase("compass")) {
                if (!sender.hasPermission("worldreset.compass"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("enable", "disable"),
                        new ArrayList<>()
                );
            }


            // SCOREBOARD
            if (args[0].equalsIgnoreCase("scoreboard")) {
                List<String> suggestions = new ArrayList<>();

                if (sender.hasPermission("worldreset.scoreboard.use")) {
                    suggestions.addAll(Arrays.asList(
                            "enable",
                            "disable",
                            "status"
                    ));
                }

                if (sender.hasPermission("worldreset.scoreboard.admin")) {
                    suggestions.add("reset");
                }

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // TEMPLATES
            if (args[0].equalsIgnoreCase("templates")) {
                if (!sender.hasPermission("worldreset.templates"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList(
                                "enable",
                                "disable",
                                "folder",
                                "status"
                        ),
                        new ArrayList<>()
                );
            }

            // DATAPACKS
            if (args[0].equalsIgnoreCase("datapacks") || args[0].equalsIgnoreCase("datapack")) {
                if (!sender.hasPermission("worldreset.datapacks"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList(
                                "enable",
                                "disable",
                                "folder",
                                "status",
                                "list"
                        ),
                        new ArrayList<>()
                );
            }


            // AUTORESET
            if (args[0].equalsIgnoreCase("autoreset")) {
                List<String> suggestions = new ArrayList<>();

                if (sender.hasPermission("worldreset.autoreset.use")) {
                    suggestions.addAll(Arrays.asList(
                            "start",
                            "stop",
                            "disable",
                            "status"
                    ));
                }

                if (sender.hasPermission("worldreset.autoreset.config")) {
                    suggestions.addAll(Arrays.asList(
                            "loop",
                            "visible",
                            "time"
                    ));
                }

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // BACKUP
            if (args[0].equalsIgnoreCase("backup")) {
                List<String> suggestions = new ArrayList<>();

                if (sender.hasPermission("worldreset.backup.list")) {
                    suggestions.add("list");
                }

                if (sender.hasPermission("worldreset.backup.create")) {
                    suggestions.addAll(Arrays.asList(
                            "enable",
                            "disable",
                            "status"
                    ));
                }

                if (sender.hasPermission("worldreset.backup.admin")) {
                    suggestions.addAll(Arrays.asList(
                            "load",
                            "clear",
                            "limit"
                    ));
                }

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // LIMBO
            if (args[0].equalsIgnoreCase("limbo")) {
                List<String> suggestions = new ArrayList<>();

                if (sender.hasPermission("worldreset.limbo.self")) {
                    suggestions.add("3");
                    suggestions.add("5");
                    suggestions.add("10");
                }

                if (sender.hasPermission("worldreset.limbo.others")) {
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        suggestions.add(p.getName());
                    }
                }

                if (sender.hasPermission("worldreset.limbo.all")) {
                    suggestions.add("delay");
                    suggestions.add("status");
                    suggestions.add("newplayers");
                    suggestions.add("startup");
                }

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }

            // LIMBOALL
            if (args[0].equalsIgnoreCase("limboall")) {
                if (!sender.hasPermission("worldreset.limbo.all"))
                    return Collections.emptyList();

                List<String> suggestions = new ArrayList<>(
                        Arrays.asList("3", "5", "10", "delay", "status", "newplayers", "startup")
                );

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // DAMAGE
            if (args[0].equalsIgnoreCase("damage") || args[0].equalsIgnoreCase("damageindicator")) {
                if (!sender.hasPermission("worldreset.damage"))
                    return Collections.emptyList();
                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("enable", "disable", "status", "duration"),
                        new ArrayList<>()
                );
            }

            // RESET
            if (args[0].equalsIgnoreCase("reset")) {
                if (!sender.hasPermission("worldreset.reset"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("3", "5", "10", "15", "30"),
                        new ArrayList<>()
                );
            }


            // SEED
            if (args[0].equalsIgnoreCase("seed")) {
                List<String> suggestions = new ArrayList<>();

                if (sender.hasPermission("worldreset.seed.use")) {
                    suggestions.addAll(Arrays.asList(
                            "enable",
                            "disable",
                            "copy",
                            "status"
                    ));
                }

                if (sender.hasPermission("worldreset.seed.config")) {
                    suggestions.add("clear");
                }

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // GIVE
            if (args[0].equalsIgnoreCase("give")) {
                if (!sender.hasPermission("worldreset.give"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("boat", "wood"),
                        new ArrayList<>()
                );
            }


            // LANGUAGEALL & LANGALL
            if (args[0].equalsIgnoreCase("languageall")
                    || args[0].equalsIgnoreCase("langall")) {
                if (hasPerm(sender, "worldreset.language.all") && hasPerm(sender, "worldreset.language"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("de", "en", "pl"),
                        new ArrayList<>()
                );
            }

            // SILENT & SILENTALL
            if (args[0].equalsIgnoreCase("silent")
                    || args[0].equalsIgnoreCase("silentall")) {
                return StringUtil.copyPartialMatches(
                        args[1],
                        Arrays.asList("enable", "disable", "status"),
                        new ArrayList<>()
                );
            }

            // HELP
            if (args[0].equalsIgnoreCase("help")
                    || args[0].equalsIgnoreCase("?")) {

                List<String> suggestions = new ArrayList<>();

                // Basic commands for all players
                suggestions.add("language");
                suggestions.add("silent");

                if (sender.hasPermission("worldreset.start"))
                    suggestions.add("start");

                if (sender.hasPermission("worldreset.reset"))
                    suggestions.add("reset");

                if (sender.hasPermission("worldreset.limbo.self") || sender.hasPermission("worldreset.limbo.others"))
                    suggestions.add("limbo");

                if (sender.hasPermission("worldreset.limbo.all"))
                    suggestions.add("limboall");

                if (sender.hasPermission("worldreset.death"))
                    suggestions.add("death");

                if (sender.hasPermission("worldreset.timer.use"))
                    suggestions.add("timer");

                if (sender.hasPermission("worldreset.autoreset.use"))
                    suggestions.add("autoreset");

                if (sender.hasPermission("worldreset.filter.use"))
                    suggestions.add("filter");

                if (sender.hasPermission("worldreset.seed.use"))
                    suggestions.add("seed");

                if (sender.hasPermission("worldreset.give"))
                    suggestions.add("give");

                if (sender.hasPermission("worldreset.templates"))
                    suggestions.add("templates");

                if (sender.hasPermission("worldreset.datapacks"))
                    suggestions.add("datapacks");

                if (sender.hasPermission("worldreset.compass"))
                    suggestions.add("compass");

                if (sender.hasPermission("worldreset.scoreboard.use"))
                    suggestions.add("scoreboard");

                if (sender.hasPermission("worldreset.backup.list"))
                    suggestions.add("backup");

                if (sender.hasPermission("worldreset.language.all") || sender.isOp()) {
                    suggestions.add("languageall");
                }

                if (sender.hasPermission("worldreset.silent.all") || sender.isOp())
                    suggestions.add("silentall");

                if (sender.hasPermission("worldreset.config.reload"))
                    suggestions.add("reload");

                return StringUtil.copyPartialMatches(
                        args[1],
                        suggestions,
                        new ArrayList<>()
                );
            }
        }


        // ARGUMENT 3
        if (args.length == 3) {

            // -------------------------
            // GIVE
            // -------------------------
            if (args[0].equalsIgnoreCase("give")) {
                if (!sender.hasPermission("worldreset.give"))
                    return Collections.emptyList();

                if (args[1].equalsIgnoreCase("boat")) {
                    return StringUtil.copyPartialMatches(
                            args[2],
                            Arrays.asList("enable", "disable", "status"),
                            new ArrayList<>()
                    );
                }

                if (args[1].equalsIgnoreCase("wood")) {
                    return StringUtil.copyPartialMatches(
                            args[2],
                            Arrays.asList(
                                    "enable",
                                    "disable",
                                    "status",
                                    "0",
                                    "5",
                                    "10",
                                    "16",
                                    "32"
                            ),
                            new ArrayList<>()
                    );
                }
            }


            // FILTER
            if (args[0].equalsIgnoreCase("filter")) {
                if (!sender.hasPermission("worldreset.filter.config"))
                    return Collections.emptyList();

                if (args[1].equalsIgnoreCase("structure")) {
                    List<String> list = new ArrayList<>(STRUCTURE_NAMES);
                    list.add("clear");

                    return StringUtil.copyPartialMatches(
                            args[2],
                            list,
                            new ArrayList<>()
                    );
                }

                if (args[1].equalsIgnoreCase("biome")
                        || args[1].equalsIgnoreCase("biom")
                        || args[1].equalsIgnoreCase("bioms")) {

                    List<String> list = new ArrayList<>(Arrays.asList(
                            "OCEANS",
                            "FORESTS",
                            "MOUNTAINS",
                            "CAVES",
                            "DESERTS",
                            "TAIGAS",
                            "RIVERS",
                            "JUNGLES",
                            "SAVANNAS",
                            "SWAMPS",
                            "PLAINS",
                            "clear"
                    ));

                    return StringUtil.copyPartialMatches(
                            args[2],
                            list,
                            new ArrayList<>()
                    );
                }

                if (args[1].equalsIgnoreCase("attempts")) {
                    String current = String.valueOf(
                            getConfig().getInt("filter.attempts", 5)
                    );

                    return StringUtil.copyPartialMatches(
                            args[2],
                            Arrays.asList(
                                    current,
                                    "3",
                                    "5",
                                    "10",
                                    "15",
                                    "20"
                            ),
                            new ArrayList<>()
                    );
                }
            }


            // TIMER
            if (args[0].equalsIgnoreCase("timer")) {
                if (!sender.hasPermission("worldreset.timer.config"))
                    return Collections.emptyList();

                if (args[1].equalsIgnoreCase("mode")) {
                    List<String> list = new ArrayList<>(
                            Arrays.asList("RTA", "IGT")
                    );

                    if (timerMode != null && list.contains(timerMode)) {
                        list.remove(timerMode);
                        list.add(0, timerMode);
                    }

                    return StringUtil.copyPartialMatches(
                            args[2],
                            list,
                            new ArrayList<>()
                    );
                }

                if (args[1].equalsIgnoreCase("scope")) {
                    List<String> list = new ArrayList<>(
                            Arrays.asList("GLOBAL", "INDIVIDUAL")
                    );

                    if (timerScope != null && list.contains(timerScope)) {
                        list.remove(timerScope);
                        list.addFirst(timerScope);
                    }

                    return StringUtil.copyPartialMatches(
                            args[2],
                            list,
                            new ArrayList<>()
                    );
                }

                if (args[1].equalsIgnoreCase("goal")) {
                    List<String> list = new ArrayList<>(
                            Arrays.asList(
                                    "ENTITY",
                                    "PORTAL",
                                    "ADVANCEMENT",
                                    "BLOCK",
                                    "ITEM",
                                    "NONE"
                            )
                    );

                    if (timerGoalType != null && list.contains(timerGoalType)) {
                        list.remove(timerGoalType);
                        list.add(0, timerGoalType);
                    }

                    return StringUtil.copyPartialMatches(
                            args[2],
                            list,
                            new ArrayList<>()
                    );
                }
            }


            // LIMBO DELAY
            if ((args[0].equalsIgnoreCase("limbo") || args[0].equalsIgnoreCase("limboall"))
                    && args[1].equalsIgnoreCase("delay")) {

                if (!sender.hasPermission("worldreset.limbo.all"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[2],
                        Arrays.asList("0", "3", "5", "10", "15"),
                        new ArrayList<>()
                );
            }


            // LIMBO NEWPLAYERS
            if ((args[0].equalsIgnoreCase("limbo") || args[0].equalsIgnoreCase("limboall"))
                    && (args[1].equalsIgnoreCase("newplayers") || args[1].equalsIgnoreCase("new") || args[1].equalsIgnoreCase("newplayer"))) {

                if (!sender.hasPermission("worldreset.limbo.all"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[2],
                        Arrays.asList("enable", "disable", "status"),
                        new ArrayList<>()
                );
            }


            // LIMBO STARTUP
            if ((args[0].equalsIgnoreCase("limbo") || args[0].equalsIgnoreCase("limboall"))
                    && (args[1].equalsIgnoreCase("startup") || args[1].equalsIgnoreCase("boot") || args[1].equalsIgnoreCase("startinlimbo"))) {

                if (!sender.hasPermission("worldreset.limbo.all"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[2],
                        Arrays.asList("enable", "disable", "status"),
                        new ArrayList<>()
                );
            }


            // AUTORESET
            if (args[0].equalsIgnoreCase("autoreset")) {
                if (!sender.hasPermission("worldreset.autoreset.config"))
                    return Collections.emptyList();

                if (args[1].equalsIgnoreCase("loop")
                        || args[1].equalsIgnoreCase("visible")) {

                    return StringUtil.copyPartialMatches(
                            args[2],
                            Arrays.asList("enable", "disable"),
                            new ArrayList<>()
                    );
                }

                if (args[1].equalsIgnoreCase("time")) {
                    return StringUtil.copyPartialMatches(
                            args[2],
                            Arrays.asList(
                                    "30s",
                                    "60s",
                                    "5m",
                                    "10m",
                                    "30m",
                                    "1h",
                                    "2h"
                            ),
                            new ArrayList<>()
                    );
                }
            }


            // LIMBO PLAYER DELAY: /wr limbo <player> [seconds]
            if (args[0].equalsIgnoreCase("limbo")) {
                if (sender.hasPermission("worldreset.limbo.others")) {
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target != null) {
                        return StringUtil.copyPartialMatches(
                                args[2],
                                Arrays.asList("3", "5", "10"),
                                new ArrayList<>()
                        );
                    }
                }
            }


            // SCOREBOARD RESET
            if (args[0].equalsIgnoreCase("scoreboard")
                    && args[1].equalsIgnoreCase("reset")) {

                if (!sender.hasPermission("worldreset.scoreboard.admin"))
                    return Collections.emptyList();

                List<String> suggestions = new ArrayList<>();

                for (Player p : Bukkit.getOnlinePlayers()) {
                    suggestions.add(p.getName());
                }

                return StringUtil.copyPartialMatches(
                        args[2],
                        suggestions,
                        new ArrayList<>()
                );
            }


            // LIMBO OTHERS
            if (args[0].equalsIgnoreCase("limbo")) {
                try {
                    Integer.parseInt(args[1]);

                    if (!sender.hasPermission("worldreset.limbo.others"))
                        return Collections.emptyList();

                    List<String> suggestions = new ArrayList<>(
                            Arrays.asList("me", "all")
                    );

                    for (Player p : Bukkit.getOnlinePlayers()) {
                        suggestions.add(p.getName());
                    }

                    return StringUtil.copyPartialMatches(
                            args[2],
                            suggestions,
                            new ArrayList<>()
                    );

                } catch (NumberFormatException ignored) {
                }
            }


            // BACKUP LIMIT
            if (args[0].equalsIgnoreCase("backup")
                    && args[1].equalsIgnoreCase("limit")) {

                if (!sender.hasPermission("worldreset.backup.admin"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[2],
                        Arrays.asList(
                                "all",
                                "3",
                                "5",
                                "10",
                                "20"
                        ),
                        new ArrayList<>()
                );
            }
        }


        // ARGUMENT 4
        if (args.length == 4) {

            // FILTER BIOME
            if (args[0].equalsIgnoreCase("filter")
                    && (args[1].equalsIgnoreCase("biome")
                    || args[1].equalsIgnoreCase("biom")
                    || args[1].equalsIgnoreCase("bioms"))) {

                if (!sender.hasPermission("worldreset.filter.config"))
                    return Collections.emptyList();

                List<String> list = new ArrayList<>();

                switch (args[2].toUpperCase()) {
                    case "OCEANS" -> list.addAll(Arrays.asList(
                            "ocean",
                            "deep_ocean",
                            "cold_ocean",
                            "deep_cold_ocean",
                            "frozen_ocean",
                            "deep_frozen_ocean",
                            "lukewarm_ocean",
                            "deep_lukewarm_ocean",
                            "warm_ocean",
                            "mushroom_fields",
                            "beach",
                            "snowy_beach",
                            "stony_shore"
                    ));

                    case "FORESTS" -> list.addAll(Arrays.asList(
                            "forest",
                            "birch_forest",
                            "dark_forest",
                            "old_growth_birch_forest",
                            "old_growth_spruce_taiga",
                            "flower_forest",
                            "cherry_grove",
                            "pale_garden",
                            "dappled_forest"
                    ));

                    case "MOUNTAINS" -> list.addAll(Arrays.asList(
                            "stony_peaks",
                            "jagged_peaks",
                            "frozen_peaks",
                            "meadow",
                            "grove",
                            "snowy_slopes",
                            "windswept_hills",
                            "windswept_gravelly_hills",
                            "windswept_forest"
                    ));

                    case "CAVES" -> list.addAll(Arrays.asList(
                            "dripstone_caves",
                            "lush_caves",
                            "deep_dark"
                    ));

                    case "DESERTS" -> list.addAll(Arrays.asList(
                            "desert",
                            "badlands",
                            "eroded_badlands",
                            "wooded_badlands"
                    ));

                    case "TAIGAS" -> list.addAll(Arrays.asList(
                            "taiga",
                            "old_growth_pine_taiga",
                            "old_growth_spruce_taiga",
                            "snowy_taiga"
                    ));

                    case "RIVERS" -> list.addAll(Arrays.asList(
                            "river",
                            "frozen_river"
                    ));

                    case "JUNGLES" -> list.addAll(Arrays.asList(
                            "jungle",
                            "sparse_jungle",
                            "bamboo_jungle"
                    ));

                    case "SAVANNAS" -> list.addAll(Arrays.asList(
                            "savanna",
                            "savanna_plateau",
                            "windswept_savanna"
                    ));

                    case "SWAMPS" -> list.addAll(Arrays.asList(
                            "swamp",
                            "mangrove_swamp"
                    ));

                    case "PLAINS" -> list.addAll(Arrays.asList(
                            "plains",
                            "sunflower_plains",
                            "snowy_plains",
                            "ice_spikes"
                    ));
                }

                return StringUtil.copyPartialMatches(
                        args[3],
                        list,
                        new ArrayList<>()
                );
            }


            // LIMBO DELAY
            if ((args[0].equalsIgnoreCase("limbo") || args[0].equalsIgnoreCase("limboall"))
                    && args[1].equalsIgnoreCase("delay")) {

                if (!sender.hasPermission("worldreset.limbo.all"))
                    return Collections.emptyList();

                return StringUtil.copyPartialMatches(
                        args[3],
                        Arrays.asList("0", "3", "5", "10", "15"),
                        new ArrayList<>()
                );
            }


            // TIMER GOAL
            if (args[0].equalsIgnoreCase("timer")
                    && args[1].equalsIgnoreCase("goal")) {

                if (!sender.hasPermission("worldreset.timer.config"))
                    return Collections.emptyList();

                // PORTAL
                if (args[2].equalsIgnoreCase("PORTAL")) {
                    return StringUtil.copyPartialMatches(
                            args[3],
                            Arrays.asList(
                                    "NETHER",
                                    "END",
                                    "OVERWORLD",
                                    "ANY"
                            ),
                            new ArrayList<>()
                    );
                }


                // ENTITY
                if (args[2].equalsIgnoreCase("ENTITY")) {
                    List<String> entities = new ArrayList<>();

                    for (EntityType type : Registry.ENTITY_TYPE) {
                        if (type.isAlive()) {
                            entities.add(type.key().value());
                        }
                    }

                    return StringUtil.copyPartialMatches(
                            args[3].toLowerCase(),
                            entities,
                            new ArrayList<>()
                    );
                }


                // ADVANCEMENT
                if (args[2].equalsIgnoreCase("ADVANCEMENT")) {
                    List<String> advs = new ArrayList<>();

                    Iterator<Advancement> it = Bukkit.advancementIterator();

                    while (it.hasNext()) {
                        Advancement adv = it.next();
                        String keyValue = adv.key().value();

                        if (!keyValue.startsWith("recipes/")) {
                            advs.add(keyValue);
                        }
                    }

                    return StringUtil.copyPartialMatches(
                            args[3].toLowerCase(),
                            advs,
                            new ArrayList<>()
                    );
                }


                // BLOCK
                if (args[2].equalsIgnoreCase("BLOCK")) {
                    List<String> blocks = new ArrayList<>();

                    for (Material mat : Registry.MATERIAL) {
                        if (mat.isBlock()) {
                            blocks.add(mat.key().value());
                        }
                    }

                    return StringUtil.copyPartialMatches(
                            args[3].toLowerCase(),
                            blocks,
                            new ArrayList<>()
                    );
                }


                // ITEM
                if (args[2].equalsIgnoreCase("ITEM")) {
                    List<String> items = new ArrayList<>();

                    for (Material mat : Registry.MATERIAL) {
                        if (mat.isItem()) {
                            items.add(mat.key().value());
                        }
                    }

                    return StringUtil.copyPartialMatches(
                            args[3].toLowerCase(),
                            items,
                            new ArrayList<>()
                    );
                }
            }
        }


        // Nothing to suggest
        return Collections.emptyList();
    }

    private long getRawLiveTime(UUID uuid) {
        if (!timerEnabled) return 0;
        if (timerScope.equals("GLOBAL")) {
            if (timerMode.equals("IGT")) {
                return globalElapsedTicks * 50L;
            } else {
                if (timerRunning) {
                    return System.currentTimeMillis() - globalStartTime;
                } else {
                    return globalElapsedTime;
                }
            }
        } else {
            if (playersFinished.contains(uuid)) {
                if (timerMode.equals("IGT")) {
                    return playerElapsedTicks.getOrDefault(uuid, 0) * 50L;
                } else {
                    return playerElapsedTimes.getOrDefault(uuid, 0L);
                }
            } else {
                if (timerMode.equals("IGT")) {
                    return playerElapsedTicks.getOrDefault(uuid, 0) * 50L;
                } else {
                    if (timerRunning) {
                        if (!playerStartTimes.containsKey(uuid)) {
                            playerStartTimes.put(uuid, System.currentTimeMillis());
                        }
                        long start = playerStartTimes.get(uuid);
                        return System.currentTimeMillis() - start;
                    } else {
                        return playerElapsedTimes.getOrDefault(uuid, 0L);
                    }
                }
            }
        }
    }

    private void loadRecordsFile() {
        recordsFile = new File(getDataFolder(), "records.yml");
        if (!recordsFile.exists()) {
            try {
                recordsFile.createNewFile();
            } catch (IOException e) {
                getLogger().severe("Could not create records.yml: " + e.getMessage());
            }
        }
        recordsConfig = YamlConfiguration.loadConfiguration(recordsFile);
    }

    private void saveRecordsFile() {
        try {
            recordsConfig.save(recordsFile);
        } catch (IOException e) {
            getLogger().severe("Could not save records.yml: " + e.getMessage());
        }
    }

    private void incrementAttempts() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID uuid = p.getUniqueId();
            String path = "players." + uuid.toString();
            int attempts = recordsConfig.getInt(path + ".attempts", 0) + 1;
            recordsConfig.set(path + ".attempts", attempts);
            recordsConfig.set(path + ".name", p.getName());
            syncScoreboard(p);
        }
        saveRecordsFile();
    }

    private void syncScoreboard(Player player) {
        try {
            org.bukkit.scoreboard.Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
            
            org.bukkit.scoreboard.Objective attemptsObj = getOrRegisterObjective(scoreboard, "wr_attempts", getMsg("attempts_1"));
            org.bukkit.scoreboard.Objective deathsObj = getOrRegisterObjective(scoreboard, "wr_deaths", getMsg("deaths"));
            org.bukkit.scoreboard.Objective completionsObj = getOrRegisterObjective(scoreboard, "wr_completions", getMsg("completions"));
            org.bukkit.scoreboard.Objective winRatioObj = getOrRegisterObjective(scoreboard, "wr_win_ratio", getMsg("win_ratio"));
            org.bukkit.scoreboard.Objective topRankObj = getOrRegisterObjective(scoreboard, "wr_top_rank", getMsg("top_rank"));
            
            // PB
            org.bukkit.scoreboard.Objective pbMsObj = getOrRegisterObjective(scoreboard, "wr_pb_ms", getMsg("pb_millis"));
            org.bukkit.scoreboard.Objective pbSecObj = getOrRegisterObjective(scoreboard, "wr_pb", getMsg("pb_seconds"));
            org.bukkit.scoreboard.Objective pbSecExplicitObj = getOrRegisterObjective(scoreboard, "wr_pb_sec", getMsg("pb_seconds_1"));
            org.bukkit.scoreboard.Objective pbMinObj = getOrRegisterObjective(scoreboard, "wr_pb_min", getMsg("pb_minutes"));
            org.bukkit.scoreboard.Objective pbTicksObj = getOrRegisterObjective(scoreboard, "wr_pb_ticks", getMsg("pb_ticks"));
            
            // Record
            org.bukkit.scoreboard.Objective top1MsObj = getOrRegisterObjective(scoreboard, "wr_top1_ms", getMsg("record_millis"));
            org.bukkit.scoreboard.Objective top1SecObj = getOrRegisterObjective(scoreboard, "wr_top1_sec", getMsg("record_seconds"));
            org.bukkit.scoreboard.Objective top1MinObj = getOrRegisterObjective(scoreboard, "wr_top1_min", getMsg("record_minutes"));
            org.bukkit.scoreboard.Objective top1TicksObj = getOrRegisterObjective(scoreboard, "wr_top1_ticks", getMsg("record_ticks"));
            
            // Last
            org.bukkit.scoreboard.Objective lastMsObj = getOrRegisterObjective(scoreboard, "wr_last_ms", getMsg("last_millis"));
            org.bukkit.scoreboard.Objective lastSecObj = getOrRegisterObjective(scoreboard, "wr_last_sec", getMsg("last_seconds"));
            org.bukkit.scoreboard.Objective lastMinObj = getOrRegisterObjective(scoreboard, "wr_last_min", getMsg("last_minutes"));
            org.bukkit.scoreboard.Objective lastTicksObj = getOrRegisterObjective(scoreboard, "wr_last_ticks", getMsg("last_ticks"));

            // Average
            org.bukkit.scoreboard.Objective avgMsObj = getOrRegisterObjective(scoreboard, "wr_avg_ms", getMsg("avg_millis"));
            org.bukkit.scoreboard.Objective avgSecObj = getOrRegisterObjective(scoreboard, "wr_avg_sec", getMsg("avg_seconds"));
            org.bukkit.scoreboard.Objective avgObj = getOrRegisterObjective(scoreboard, "wr_avg", getMsg("avg_seconds_1"));
            org.bukkit.scoreboard.Objective avgMinObj = getOrRegisterObjective(scoreboard, "wr_avg_min", getMsg("avg_minutes"));
            org.bukkit.scoreboard.Objective avgTicksObj = getOrRegisterObjective(scoreboard, "wr_avg_ticks", getMsg("avg_ticks"));

            // Total
            org.bukkit.scoreboard.Objective totalMsObj = getOrRegisterObjective(scoreboard, "wr_total_time_ms", getMsg("total_millis"));
            org.bukkit.scoreboard.Objective totalSecObj = getOrRegisterObjective(scoreboard, "wr_total_time_sec", getMsg("total_seconds"));
            org.bukkit.scoreboard.Objective totalMinObj = getOrRegisterObjective(scoreboard, "wr_total_time_min", getMsg("total_minutes"));
            org.bukkit.scoreboard.Objective totalTicksObj = getOrRegisterObjective(scoreboard, "wr_total_time_ticks", getMsg("total_ticks"));

            // --- NEW OBJECTIVES ---
            World w = Bukkit.getWorld(gameWorldName);
            long seedVal = w != null ? w.getSeed() : 0L;
            int seedLower32 = (int) seedVal;
            
            org.bukkit.scoreboard.Objective seedObj = getOrRegisterObjective(scoreboard, "wr_seed", getMsg("seed"));

            int activePlayers = w != null ? w.getPlayers().size() : 0;
            org.bukkit.scoreboard.Objective playersActiveObj = getOrRegisterObjective(scoreboard, "wr_players_active", getMsg("active_players"));

            int resetOnDeathVal = deathLimit == 1 ? 1 : 0;
            org.bukkit.scoreboard.Objective deathResetObj = getOrRegisterObjective(scoreboard, "wr_death_reset", getMsg("death_reset"));
            
            org.bukkit.scoreboard.Objective runDeathsObj = getOrRegisterObjective(scoreboard, "wr_run_deaths", getMsg("run_deaths"));
            org.bukkit.scoreboard.Objective livesLeftObj = getOrRegisterObjective(scoreboard, "wr_lives_left", getMsg("lives_left"));

            int timerStatusVal = goalReachedPause ? 2 : (timerRunning ? 1 : 0);
            org.bukkit.scoreboard.Objective timerStatusObj = getOrRegisterObjective(scoreboard, "wr_timer_status", getMsg("timer_status"));

            int timerModeVal = timerMode != null && timerMode.equalsIgnoreCase("IGT") ? 2 : 1;
            org.bukkit.scoreboard.Objective timerModeObj = getOrRegisterObjective(scoreboard, "wr_timer_mode", getMsg("timer_mode"));

            int timerScopeVal = timerScope != null && timerScope.equalsIgnoreCase("INDIVIDUAL") ? 2 : 1;
            org.bukkit.scoreboard.Objective timerScopeObj = getOrRegisterObjective(scoreboard, "wr_timer_scope", getMsg("timer_scope"));

            UUID uuid = player.getUniqueId();
            int playerFinishedVal = playersFinished.contains(uuid) ? 1 : 0;
            org.bukkit.scoreboard.Objective playerFinishedObj = getOrRegisterObjective(scoreboard, "wr_player_finished", getMsg("finished"));

            int goalTypeVal = 0;
            if (timerGoalType != null) {
                switch (timerGoalType.toUpperCase()) {
                    case "PORTAL": goalTypeVal = 1; break;
                    case "ENTITY": goalTypeVal = 2; break;
                    case "ADVANCEMENT": goalTypeVal = 3; break;
                    case "BLOCK": goalTypeVal = 4; break;
                    case "ITEM": goalTypeVal = 5; break;
                }
            }
            org.bukkit.scoreboard.Objective goalTypeObj = getOrRegisterObjective(scoreboard, "wr_goal_type", getMsg("goal_type"));

            int difficultyVal = 2;
            World gameWorld = Bukkit.getWorld(gameWorldName);
            Difficulty bukkitDiff = gameWorld != null ? gameWorld.getDifficulty() : getServerDifficulty();
            if (bukkitDiff != null) {
                switch (bukkitDiff) {
                    case PEACEFUL: difficultyVal = 0; break;
                    case EASY: difficultyVal = 1; break;
                    case NORMAL: difficultyVal = 2; break;
                    case HARD: difficultyVal = 3; break;
                }
            }
            org.bukkit.scoreboard.Objective difficultyObj = getOrRegisterObjective(scoreboard, "wr_difficulty", getMsg("difficulty"));

            String filterStruct = getConfig().getString("filter.structure", "");
            String filterBiome = getConfig().getString("filter.biome", "");
            int filterActiveVal = (filterStruct != null && !filterStruct.isEmpty()) || (filterBiome != null && !filterBiome.isEmpty()) ? 1 : 0;
            org.bukkit.scoreboard.Objective filterActiveObj = getOrRegisterObjective(scoreboard, "wr_filter_active", getMsg("filter_active"));

            String path = "players." + uuid.toString();
            int attempts = recordsConfig.getInt(path + ".attempts", 0);
            int deaths = recordsConfig.getInt(path + ".deaths", 0);
            int completions = recordsConfig.getInt(path + ".completions", 0);
            int winRatio = attempts > 0 ? (completions * 100) / attempts : 0;
            
            long pb = recordsConfig.getLong(path + ".pb", -1);
            int pbMs = pb > 0 ? (int) pb : 0;
            int pbSec = pb > 0 ? (int) (pb / 1000L) : 0;
            int pbMin = pb > 0 ? (int) (pb / 60000L) : 0;
            int pbTicks = pb > 0 ? (int) (pb / 50L) : 0;

            long lastTime = recordsConfig.getLong(path + ".last_time", -1);
            int lastMs = lastTime > 0 ? (int) lastTime : 0;
            int lastSec = lastTime > 0 ? (int) (lastTime / 1000L) : 0;
            int lastMin = lastTime > 0 ? (int) (lastTime / 60000L) : 0;
            int lastTicks = lastTime > 0 ? (int) (lastTime / 50L) : 0;

            long totalCompletionTime = recordsConfig.getLong(path + ".total_completion_time", -1);
            if (totalCompletionTime == -1) {
                if (completions > 0 && pb > 0) {
                    totalCompletionTime = pb * completions;
                } else {
                    totalCompletionTime = 0;
                }
            }
            int totalMs = (int) totalCompletionTime;
            int totalSec = (int) (totalCompletionTime / 1000L);
            int totalMin = (int) (totalCompletionTime / 60000L);
            int totalTicks = (int) (totalCompletionTime / 50L);

            long avgTime = completions > 0 ? totalCompletionTime / completions : 0;
            int avgMs = (int) avgTime;
            int avgSec = (int) (avgTime / 1000L);
            int avgMin = (int) (avgTime / 60000L);
            int avgTicks = (int) (avgTime / 50L);

            int topRank = 0;
            List<Map<?, ?>> list = (List<Map<?, ?>>) recordsConfig.getMapList("leaderboard");
            if (list != null) {
                for (int i = 0; i < list.size(); i++) {
                    if (uuid.toString().equals(list.get(i).get("uuid"))) {
                        topRank = i + 1;
                        break;
                    }
                }
            }

            long top1 = -1;
            if (list != null && !list.isEmpty()) {
                top1 = ((Number) list.getFirst().get("time")).longValue();
            }
            int top1Ms = top1 > 0 ? (int) top1 : 0;
            int top1Sec = top1 > 0 ? (int) (top1 / 1000L) : 0;
            int top1Min = top1 > 0 ? (int) (top1 / 60000L) : 0;
            int top1Ticks = top1 > 0 ? (int) (top1 / 50L) : 0;

            String name = player.getName();
            attemptsObj.getScore(name).setScore(attempts);
            deathsObj.getScore(name).setScore(deaths);
            completionsObj.getScore(name).setScore(completions);
            winRatioObj.getScore(name).setScore(winRatio);
            topRankObj.getScore(name).setScore(topRank);
            
            pbMsObj.getScore(name).setScore(pbMs);
            pbSecObj.getScore(name).setScore(pbSec);
            pbSecExplicitObj.getScore(name).setScore(pbSec);
            pbMinObj.getScore(name).setScore(pbMin);
            pbTicksObj.getScore(name).setScore(pbTicks);
            
            top1MsObj.getScore(name).setScore(top1Ms);
            top1SecObj.getScore(name).setScore(top1Sec);
            top1MinObj.getScore(name).setScore(top1Min);
            top1TicksObj.getScore(name).setScore(top1Ticks);
            
            lastMsObj.getScore(name).setScore(lastMs);
            lastSecObj.getScore(name).setScore(lastSec);
            lastMinObj.getScore(name).setScore(lastMin);
            lastTicksObj.getScore(name).setScore(lastTicks);

            avgMsObj.getScore(name).setScore(avgMs);
            avgSecObj.getScore(name).setScore(avgSec);
            avgObj.getScore(name).setScore(avgSec);
            avgMinObj.getScore(name).setScore(avgMin);
            avgTicksObj.getScore(name).setScore(avgTicks);

            totalMsObj.getScore(name).setScore(totalMs);
            totalSecObj.getScore(name).setScore(totalSec);
            totalMinObj.getScore(name).setScore(totalMin);
            totalTicksObj.getScore(name).setScore(totalTicks);

            // Set scores for new objectives
            seedObj.getScore(name).setScore(seedLower32);
            playersActiveObj.getScore(name).setScore(activePlayers);
            deathResetObj.getScore(name).setScore(resetOnDeathVal);
            timerStatusObj.getScore(name).setScore(timerStatusVal);
            timerModeObj.getScore(name).setScore(timerModeVal);
            timerScopeObj.getScore(name).setScore(timerScopeVal);
            playerFinishedObj.getScore(name).setScore(playerFinishedVal);
            goalTypeObj.getScore(name).setScore(goalTypeVal);
            difficultyObj.getScore(name).setScore(difficultyVal);
            filterActiveObj.getScore(name).setScore(filterActiveVal);
            
            runDeathsObj.getScore(name).setScore(currentRunDeaths);
            int livesLeftVal = deathLimit > 0 ? Math.max(0, deathLimit - currentRunDeaths) : 0;
            livesLeftObj.getScore(name).setScore(livesLeftVal);

        } catch (Exception e) {
            getLogger().warning("Failed to sync player scoreboard: " + e.getMessage());
        }
    }

    private org.bukkit.scoreboard.Objective getOrRegisterObjective(org.bukkit.scoreboard.Scoreboard scoreboard, String name, String displayName) {
        org.bukkit.scoreboard.Objective obj = scoreboard.getObjective(name);
        Component displayComponent = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(displayName);
        if (obj == null) {
            obj = scoreboard.registerNewObjective(name, org.bukkit.scoreboard.Criteria.DUMMY, displayComponent);
        }
        if (!obj.displayName().equals(displayComponent)) {
            obj.displayName(displayComponent);
        }
        return obj;
    }

    private void syncAllScoreboards() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            syncScoreboard(p);
        }
    }

    private void updateLeaderboard(String name, UUID uuid, long time, long seed) {
        List<Map<?, ?>> rawList = recordsConfig.getMapList("leaderboard");
        List<Map<String, Object>> list = new ArrayList<>();
        if (rawList != null) {
            for (Map<?, ?> m : rawList) {
                Map<String, Object> entry = new HashMap<>();
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    entry.put(e.getKey().toString(), e.getValue());
                }
                list.add(entry);
            }
        }

        Map<String, Object> existingEntry = null;
        for (Map<String, Object> entry : list) {
            if (uuid.toString().equals(entry.get("uuid"))) {
                existingEntry = entry;
                break;
            }
        }

        if (existingEntry != null) {
            long oldTime = ((Number) existingEntry.get("time")).longValue();
            if (time < oldTime) {
                existingEntry.put("time", time);
                existingEntry.put("date", new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm:ss").format(new java.util.Date()));
                existingEntry.put("seed", String.valueOf(seed));
                existingEntry.put("player", name);
            }
        } else {
            Map<String, Object> entry = new HashMap<>();
            entry.put("player", name);
            entry.put("uuid", uuid.toString());
            entry.put("time", time);
            entry.put("date", new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm:ss").format(new java.util.Date()));
            entry.put("seed", String.valueOf(seed));
            list.add(entry);
        }

        list.sort((m1, m2) -> Long.compare(((Number) m1.get("time")).longValue(), ((Number) m2.get("time")).longValue()));

        if (list.size() > 10) {
            list = new ArrayList<>(list.subList(0, 10));
        }

        recordsConfig.set("leaderboard", list);
    }

    private void sendTitleToPlayer(Player p, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        if (title == null) title = "";
        if (subtitle == null) subtitle = "";
        Component titleComponent = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(title);
        Component subtitleComponent = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(subtitle);
        net.kyori.adventure.title.Title.Times times = net.kyori.adventure.title.Title.Times.times(
                java.time.Duration.ofMillis(fadeIn * 50L),
                java.time.Duration.ofMillis(stay * 50L),
                java.time.Duration.ofMillis(fadeOut * 50L)
        );
        p.showTitle(net.kyori.adventure.title.Title.title(titleComponent, subtitleComponent, times));
    }

    public class WorldResetExpansion extends me.clip.placeholderapi.expansion.PlaceholderExpansion {
        @Override
        public @NotNull String getAuthor() {
            return "vipluk";
        }

        @Override
        public @NotNull String getIdentifier() {
            return "worldreset";
        }

        @Override
        public @NotNull String getVersion() {
            return Main.this.getPluginMeta().getVersion();
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public String onRequest(OfflinePlayer player, @NotNull String params) {
            if (player == null) return "";
            UUID uuid = player.getUniqueId();
            String lang = playerLanguages.getOrDefault(uuid, getConfig().getString("language", "en"));
            boolean isPl = lang.equalsIgnoreCase("pl");
            boolean isDe = lang.equalsIgnoreCase("de");
            String emptyFallback = isPl ? "Brak" : (isDe ? "Keine" : "None");

            if (params.equalsIgnoreCase("timer")) {
                long elapsed = getRawLiveTime(uuid);
                return formatTime(elapsed, false);
            }
            if (params.equalsIgnoreCase("timer_ms")) {
                long elapsed = getRawLiveTime(uuid);
                return formatTime(elapsed, true);
            }
            if (params.equalsIgnoreCase("timer_status")) {
                if (goalReachedPause) return getMsgRaw(player, "finished_1");
                return timerRunning ? getMsgRaw(player, "running_1") : getMsgRaw(player, "paused_1");
            }
            if (params.equalsIgnoreCase("timer_mode")) {
                return timerMode != null ? timerMode : "RTA";
            }
            if (params.equalsIgnoreCase("timer_scope")) {
                return timerScope != null ? timerScope : "GLOBAL";
            }
            if (params.equalsIgnoreCase("timer_raw")) {
                return String.valueOf(getRawLiveTime(uuid));
            }
            if (params.equalsIgnoreCase("timer_raw_ms")) {
                return String.valueOf(getRawLiveTime(uuid));
            }
            if (params.equalsIgnoreCase("timer_raw_sec")) {
                return String.valueOf(getRawLiveTime(uuid) / 1000L);
            }
            if (params.equalsIgnoreCase("timer_raw_min")) {
                return String.valueOf(getRawLiveTime(uuid) / 60000L);
            }
            if (params.equalsIgnoreCase("timer_raw_ticks")) {
                return String.valueOf(getRawLiveTime(uuid) / 50L);
            }
            if (params.equalsIgnoreCase("goal_type")) {
                return timerGoalType != null ? timerGoalType : "NONE";
            }
            if (params.equalsIgnoreCase("goal_value")) {
                return timerGoalValue != null ? timerGoalValue : "";
            }
            if (params.equalsIgnoreCase("player_finished")) {
                return playersFinished.contains(uuid) ? getMsgRaw(player, "finished_2") : getMsgRaw(player, "running_2");
            }
            if (params.equalsIgnoreCase("seed")) {
                World w = Bukkit.getWorld(gameWorldName);
                return w != null ? String.valueOf(w.getSeed()) : "0";
            }
            if (params.equalsIgnoreCase("death_reset")) {
                return getConfig().getBoolean("reset-on-death", false) ? getMsgRaw(player, "enabled_5") : getMsgRaw(player, "disabled_4");
            }
            if (params.equalsIgnoreCase("world_name")) {
                return gameWorldName;
            }
            if (params.equalsIgnoreCase("players_active")) {
                World w = Bukkit.getWorld(gameWorldName);
                return w != null ? String.valueOf(w.getPlayers().size()) : "0";
            }
            if (params.equalsIgnoreCase("filter_active")) {
                String filterStruct = getConfig().getString("filter.structure", "");
                String filterBiome = getConfig().getString("filter.biome", "");
                boolean active = (filterStruct != null && !filterStruct.isEmpty()) || (filterBiome != null && !filterBiome.isEmpty());
                return active ? getMsgRaw(player, "yes_5") : getMsgRaw(player, "no_5");
            }
            if (params.equalsIgnoreCase("filter_biome")) {
                String filterBiome = getConfig().getString("filter.biome", "");
                return (filterBiome != null && !filterBiome.isEmpty()) ? filterBiome : getMsgRaw(player, "none_2");
            }
            if (params.equalsIgnoreCase("filter_structure")) {
                String filterStruct = getConfig().getString("filter.structure", "");
                return (filterStruct != null && !filterStruct.isEmpty()) ? filterStruct : getMsgRaw(player, "none_3");
            }
            if (params.equalsIgnoreCase("difficulty")) {
                World gameWorld = Bukkit.getWorld(gameWorldName);
                Difficulty diff = gameWorld != null ? gameWorld.getDifficulty() : getServerDifficulty();
                if (diff == null) return getMsgRaw(player, "normal");
                if (isPl) {
                    return switch(diff) {
                        case PEACEFUL -> "Pokojowy";
                        case EASY -> "Łatwy";
                        case NORMAL -> "Normalny";
                        case HARD -> "Trudny";
                    };
                }
                if (isDe) {
                    return switch(diff) {
                        case PEACEFUL -> "Friedlich";
                        case EASY -> "Einfach";
                        case NORMAL -> "Normal";
                        case HARD -> "Schwer";
                    };
                }
                return diff.name();
            }
            if (params.equalsIgnoreCase("goal")) {
                if (timerGoalType == null || timerGoalType.equalsIgnoreCase("NONE")) {
                    return getMsgRaw(player, "none_4");
                }
                String typeStr = timerGoalType;
                if (isPl) {
                    typeStr = switch(timerGoalType.toUpperCase()) {
                        case "PORTAL" -> "Portal";
                        case "ENTITY" -> "Zabicie";
                        case "ADVANCEMENT" -> "Osiągnięcie";
                        case "BLOCK" -> "Zniszczenie Bloku";
                        case "ITEM" -> "Przedmiot";
                        default -> timerGoalType;
                    };
                } else if (isDe) {
                    typeStr = switch(timerGoalType.toUpperCase()) {
                        case "PORTAL" -> "Portal";
                        case "ENTITY" -> "Tötung";
                        case "ADVANCEMENT" -> "Fortschritt";
                        case "BLOCK" -> "Blockabbau";
                        case "ITEM" -> "Gegenstand";
                        default -> timerGoalType;
                    };
                }
                return typeStr + ": " + (timerGoalValue != null ? timerGoalValue : "");
            }

            // ---- PERSONAL BESTS (PB) ----
            if (params.equalsIgnoreCase("pb")) {
                long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                return pb == -1 ? emptyFallback : formatTime(pb, true);
            }
            if (params.equalsIgnoreCase("pb_raw") || params.equalsIgnoreCase("pb_ms")) {
                return String.valueOf(recordsConfig.getLong("players." + uuid.toString() + ".pb", 0));
            }
            if (params.equalsIgnoreCase("pb_sec")) {
                long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                return pb == -1 ? "0" : String.valueOf(pb / 1000L);
            }
            if (params.equalsIgnoreCase("pb_min")) {
                long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                return pb == -1 ? "0" : String.valueOf(pb / 60000L);
            }
            if (params.equalsIgnoreCase("pb_ticks")) {
                long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                return pb == -1 ? "0" : String.valueOf(pb / 50L);
            }
            if (params.equalsIgnoreCase("pb_date")) {
                return recordsConfig.getString("players." + uuid.toString() + ".pb_date", emptyFallback);
            }
            if (params.equalsIgnoreCase("attempts")) {
                return String.valueOf(recordsConfig.getInt("players." + uuid.toString() + ".attempts", 0));
            }
            if (params.equalsIgnoreCase("deaths")) {
                return String.valueOf(recordsConfig.getInt("players." + uuid.toString() + ".deaths", 0));
            }
            if (params.equalsIgnoreCase("run_deaths")) {
                return String.valueOf(currentRunDeaths);
            }
            if (params.equalsIgnoreCase("lives_left")) {
                return String.valueOf(deathLimit > 0 ? Math.max(0, deathLimit - currentRunDeaths) : 0);
            }
            if (params.equalsIgnoreCase("completions")) {
                return String.valueOf(recordsConfig.getInt("players." + uuid.toString() + ".completions", 0));
            }
            if (params.equalsIgnoreCase("win_ratio")) {
                int attempts = recordsConfig.getInt("players." + uuid.toString() + ".attempts", 0);
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                int winRatio = attempts > 0 ? (completions * 100) / attempts : 0;
                return String.valueOf(winRatio);
            }

            // ---- LAST RUNS ----
            if (params.equalsIgnoreCase("last_ms")) {
                long lastTime = recordsConfig.getLong("players." + uuid.toString() + ".last_time", -1);
                return lastTime == -1 ? "0" : String.valueOf(lastTime);
            }
            if (params.equalsIgnoreCase("last_sec")) {
                long lastTime = recordsConfig.getLong("players." + uuid.toString() + ".last_time", -1);
                return lastTime == -1 ? "0" : String.valueOf(lastTime / 1000L);
            }
            if (params.equalsIgnoreCase("last_min")) {
                long lastTime = recordsConfig.getLong("players." + uuid.toString() + ".last_time", -1);
                return lastTime == -1 ? "0" : String.valueOf(lastTime / 60000L);
            }
            if (params.equalsIgnoreCase("last_ticks")) {
                long lastTime = recordsConfig.getLong("players." + uuid.toString() + ".last_time", -1);
                return lastTime == -1 ? "0" : String.valueOf(lastTime / 50L);
            }

            // ---- AVERAGE COMPLETION ----
            if (params.equalsIgnoreCase("avg") || params.equalsIgnoreCase("avg_formatted")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                if (completions <= 0) return emptyFallback;
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                long avg = total / completions;
                return formatTime(avg, true);
            }
            if (params.equalsIgnoreCase("avg_ms")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                if (completions <= 0) return "0";
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf(total / completions);
            }
            if (params.equalsIgnoreCase("avg_sec")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                if (completions <= 0) return "0";
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf((total / completions) / 1000L);
            }
            if (params.equalsIgnoreCase("avg_min")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                if (completions <= 0) return "0";
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf((total / completions) / 60000L);
            }
            if (params.equalsIgnoreCase("avg_ticks")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                if (completions <= 0) return "0";
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf((total / completions) / 50L);
            }

            // ---- TOTAL CUMULATIVE TIME ----
            if (params.equalsIgnoreCase("total_time") || params.equalsIgnoreCase("total_time_formatted")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return total <= 0 ? emptyFallback : formatTime(total, true);
            }
            if (params.equalsIgnoreCase("total_time_ms")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf(total);
            }
            if (params.equalsIgnoreCase("total_time_sec")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf(total / 1000L);
            }
            if (params.equalsIgnoreCase("total_time_min")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf(total / 60000L);
            }
            if (params.equalsIgnoreCase("total_time_ticks")) {
                int completions = recordsConfig.getInt("players." + uuid.toString() + ".completions", 0);
                long total = recordsConfig.getLong("players." + uuid.toString() + ".total_completion_time", -1);
                if (total == -1) {
                    long pb = recordsConfig.getLong("players." + uuid.toString() + ".pb", -1);
                    total = pb > 0 ? pb * completions : 0;
                }
                return String.valueOf(total / 50L);
            }

            // ---- AUTORESET PLACEHOLDERS ----
            if (params.equalsIgnoreCase("autoreset")) {
                if (!autoResetEnabled) return "0:00";
                return formatAutoResetTime(autoResetRemainingSeconds);
            }
            if (params.equalsIgnoreCase("autoreset_sec")) {
                if (!autoResetEnabled) return "0";
                return String.valueOf(autoResetRemainingSeconds);
            }
            if (params.equalsIgnoreCase("autoreset_min")) {
                if (!autoResetEnabled) return "0";
                return String.valueOf(autoResetRemainingSeconds / 60);
            }
            if (params.equalsIgnoreCase("autoreset_ticks")) {
                if (!autoResetEnabled) return "0";
                return String.valueOf(autoResetRemainingSeconds * 20);
            }
            if (params.equalsIgnoreCase("autoreset_total")) {
                if (!autoResetEnabled) return "0:00";
                return formatAutoResetTime(autoResetTotalSeconds);
            }
            if (params.equalsIgnoreCase("autoreset_total_sec")) {
                if (!autoResetEnabled) return "0";
                return String.valueOf(autoResetTotalSeconds);
            }
            if (params.equalsIgnoreCase("autoreset_status")) {
                if (!autoResetEnabled) return getMsgRaw(player, "disabled_5");
                if (autoResetPaused) return getMsgRaw(player, "paused_2");
                return getMsgRaw(player, "running_3");
            }
            if (params.equalsIgnoreCase("autoreset_loop")) {
                return autoResetLoop ? getMsgRaw(player, "yes_6") : getMsgRaw(player, "no_6");
            }
            if (params.equalsIgnoreCase("autoreset_enabled")) {
                return autoResetEnabled ? getMsgRaw(player, "yes_7") : getMsgRaw(player, "no_7");
            }

            // ---- SERVER LEADERBOARDS ----
            if (params.toLowerCase().startsWith("top_")) {
                String[] parts = params.split("_");
                if (parts.length == 4) {
                    String type = parts[1].toLowerCase(); // "player", "time", "date", "seed", "ticks", "ms", "sec", "min"
                    try {
                        int rank = Integer.parseInt(parts[3]);
                        List<Map<?, ?>> list = (List<Map<?, ?>>) recordsConfig.getMapList("leaderboard");
                        if (list != null && rank > 0 && rank <= list.size()) {
                            Map<?, ?> entry = list.get(rank - 1);
                            long rawTime = ((Number) entry.get("time")).longValue();
                            switch (type) {
                                case "player": return String.valueOf(entry.get("player"));
                                case "time": return formatTime(rawTime, true);
                                case "ticks": return String.valueOf(rawTime / 50L);
                                case "ms": return String.valueOf(rawTime);
                                case "sec": return String.valueOf(rawTime / 1000L);
                                case "min": return String.valueOf(rawTime / 60000L);
                                case "date": return String.valueOf(entry.get("date"));
                                case "seed": return String.valueOf(entry.get("seed"));
                            }
                        } else {
                            return emptyFallback;
                        }
                    } catch (Exception ignored) {}
                }
            }

            return null;
        }
    }
}
