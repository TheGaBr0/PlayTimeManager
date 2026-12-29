package me.thegabro.playtimemanager.Goals;

import com.cronutils.descriptor.CronDescriptor;
import com.cronutils.model.CronType;
import com.cronutils.model.definition.CronDefinitionBuilder;
import com.cronutils.parser.CronParser;
import me.thegabro.playtimemanager.Database.DatabaseHandler;
import me.thegabro.playtimemanager.ExternalPluginSupport.LuckPerms.LuckPermsManager;
import me.thegabro.playtimemanager.PlayTimeManager;
import me.thegabro.playtimemanager.Users.DBUser;
import me.thegabro.playtimemanager.Users.DBUsersManager;
import me.thegabro.playtimemanager.Users.OnlineUser;
import me.thegabro.playtimemanager.Users.OnlineUsersManager;
import me.thegabro.playtimemanager.Utils;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.quartz.CronExpression;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public class Goal {
    // Fields
    private final PlayTimeManager plugin;
    private final GoalsManager goalsManager = GoalsManager.getInstance();
    private final OnlineUsersManager onlineUsersManager = OnlineUsersManager.getInstance();
    private final DBUsersManager dbUsersManager = DBUsersManager.getInstance();
    private String name;
    private File goalFile; // not final: it follows the goal when it is renamed
    private final GoalRewardRequirement requirements;
    private ArrayList<String> rewardPermissions = new ArrayList<>();
    private ArrayList<String> rewardCommands = new ArrayList<>();
    private String goalMessage;
    private String goalSound;
    private boolean active;
    private boolean isRepeatable;
    private String completionCheckInterval;
    private String checkTimeTimezone;
    private boolean verbose;
    private CronExpression cronExpression;
    private String checkTimeToText;
    private TimeZone timezone;
    private BukkitTask completionCheckTask;
    private Date nextIntervalCheckCron;
    private final Map<String, String> goalMessageReplacements;
    private Date nextIntervalCheck; // Track next check time for interval mode
    private boolean offlineRewards;
    private boolean perPlayerCheck;
    // One BukkitTask per online player, keyed by player UUID; only populated when perPlayerCheck is true
    private final Map<String, BukkitTask> playerCheckTasks = new ConcurrentHashMap<>();

    private boolean useCronExpression = true; // true for cron, false for seconds
    private long intervalSeconds = 900; // default 15 minutes in seconds

    public Goal(PlayTimeManager plugin, String name) {
        this.plugin = plugin;
        this.name = name;
        this.goalFile = new File(plugin.getDataFolder() + File.separator + "Goals" + File.separator + name + ".yml");
        this.requirements = new GoalRewardRequirement();
        this.goalMessageReplacements = new HashMap<>();

        loadFromFile();
        validateConfiguration();

        if (active) {
            restartCompletionCheckTask();
        }
    }

    public Goal(PlayTimeManager plugin, String name, boolean active) {
        this.plugin = plugin;
        this.name = name;
        this.goalFile = new File(plugin.getDataFolder() + File.separator + "Goals" + File.separator + name + ".yml");
        this.requirements = new GoalRewardRequirement();
        this.goalMessageReplacements = new HashMap<>();

        this.active = active;

        loadFromFile();
        validateConfiguration();
        saveToFile();

        if (this.active) {
            restartCompletionCheckTask();
        }
    }

    public void loadPlayersJoinedDuringTimeWindow(Consumer<List<DBUser>> callback) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Instant since;
                if (useCronExpression) {
                    Date now = new Date();
                    Date firstTrigger = cronExpression.getNextValidTimeAfter(now);
                    Date secondTrigger = cronExpression.getNextValidTimeAfter(firstTrigger);
                    long intervalMillis = secondTrigger.getTime() - firstTrigger.getTime();
                    since = Instant.now().minusSeconds(intervalMillis / 1000);
                } else {
                    since = Instant.now().minusSeconds(intervalSeconds);
                }

                List<String> uuids = DatabaseHandler.getInstance().getPlayerDAO().getPlayersSeenSince(since);

                // Resolve all UUIDs concurrently, each via a CompletableFuture
                List<CompletableFuture<DBUser>> futures = uuids.stream()
                        .map(uuid -> {
                            CompletableFuture<DBUser> future = new CompletableFuture<>();
                            dbUsersManager.getUserFromUUIDAsyncWithContext(uuid, "time-window-load", future::complete);
                            return future;
                        })
                        .toList();

                List<DBUser> loadedUsers = CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                        .thenApply(v -> futures.stream()
                                .map(CompletableFuture::join)
                                .filter(user -> user != null && !user.isOnline())
                                .toList())
                        .get();
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (callback != null) {
                        callback.accept(Collections.unmodifiableList(loadedUsers));
                    }
                });

            } catch (Exception e) {
                plugin.getLogger().severe("Error while loading players joined during time window: " + e.getMessage());
                e.printStackTrace();
                if (callback != null) {
                    Bukkit.getScheduler().runTask(plugin, () -> callback.accept(Collections.emptyList()));
                }
            }
        });
    }

    private void validateConfiguration() {
        try {
            parseCheckTimeInterval(completionCheckInterval);

            if ("utc".equalsIgnoreCase(checkTimeTimezone)) {
                this.timezone = TimeZone.getTimeZone("UTC");
            } else {
                this.timezone = TimeZone.getDefault();
            }

            if (useCronExpression && cronExpression != null) {
                this.cronExpression.setTimeZone(timezone);
            }
            saveToFile();

        } catch(Exception e) {
            plugin.getLogger().severe("Invalid check-time-interval configuration in goal " + name + "! Setting the goal as inactive: " + e.getMessage());
            setActivation(false);
        }
    }

    private void parseCheckTimeInterval(String interval) throws Exception {
        if (interval == null || interval.trim().isEmpty()) {
            interval = "900"; // default 900 seconds (15 minutes)
        }
        try {
            // Try to parse as a long (seconds)
            long seconds = Long.parseLong(interval.trim());
            if (seconds <= 0) {
                throw new IllegalArgumentException("Interval in seconds must be positive");
            }
            this.intervalSeconds = seconds;
            this.useCronExpression = false;
            this.cronExpression = null;

        } catch (NumberFormatException e) {
            // Not a number, try parsing as cron expression
            this.cronExpression = new CronExpression(interval);
            this.useCronExpression = true;
        }

        translateCheckTimeToText();
        if (verbose) {
            if(active){
                plugin.getLogger().info("Goal " + name + " completion check will occur "+ checkTimeToText);
            }else{
                plugin.getLogger().info("Goal " + name + " completion set to occur "+ checkTimeToText + " when the goal will be reactivated");
            }
        }
    }

    // Core file operations
    protected void loadFromFile() {
        if (goalFile.exists()) {
            FileConfiguration config = YamlConfiguration.loadConfiguration(goalFile);
            requirements.setTime(config.getLong("requirements.time", Long.MAX_VALUE));
            requirements.setPermissions(new ArrayList<>(config.getStringList("requirements.permissions")));
            requirements.setPlaceholderConditions(new ArrayList<>(config.getStringList("requirements.placeholders")));
            goalMessage = config.getString("goal-message", getDefaultGoalMessage());
            goalSound = config.getString("goal-sound", getDefaultGoalSound());
            rewardPermissions = new ArrayList<>(config.getStringList("rewards.permissions"));
            rewardCommands = new ArrayList<>(config.getStringList("rewards.commands"));
            active = config.getBoolean("active", false);
            isRepeatable = config.getBoolean("repeatable", false);
            offlineRewards = config.getBoolean("offline-rewards", false);
            completionCheckInterval = config.getString("check-time-interval", "900");
            checkTimeTimezone = config.getString("check-time-timezone", "server");
            verbose = config.getBoolean("verbose", false);
            perPlayerCheck = config.getBoolean("per-player-check", false);
        } else {
            goalMessage = getDefaultGoalMessage();
            goalSound = getDefaultGoalSound();
            rewardPermissions = new ArrayList<>();
            rewardCommands = new ArrayList<>();
            isRepeatable = false;
            offlineRewards = false;
            completionCheckInterval = "900";
            checkTimeTimezone = "server";
            verbose = false;
            perPlayerCheck = false;
        }
    }

    protected void saveToFile() {
        try {
            if (!goalFile.exists()) {
                goalFile.getParentFile().mkdirs();
                goalFile.createNewFile();
            }

            FileConfiguration config = new YamlConfiguration();
            config.options().setHeader(Arrays.asList(
                    "active:",
                    "  - Determines whether this goal is enabled and tracked by the plugin.",
                    "  - Set to 'true' to enable the goal and track player progress.",
                    "  - Set to 'false' (default) to disable the goal without deleting it.",
                    "",
                    "repeatable:",
                    "  - Determines whether the goal can be completed multiple times by a player.",
                    "  - Set to 'true' if players should be able to complete it again after finishing.",
                    "  - Set to 'false' if it should only be completed once.",
                    "",
                    "offline-rewards:",
                    "  - If true, players who are offline when completing the goal will receive rewards when they next log in.",
                    "  - Note: Currently, only players who were online during the last completion check interval are eligible.",
                    "    For example, if the goal is checked daily and a player does not join within that day, they will not receive the reward.",
                    "",
                    "check-time-interval:",
                    "  - Defines the completion check time rate for the goal.",
                    "  - Can be set in two formats:",
                    "",
                    "  FORMAT 1 - SECONDS (number only):",
                    "    - Enter a number representing seconds (e.g., 900 for 15 minutes)",
                    "    - The check will start immediately after server reload/restart",
                    "    - Subsequent checks will occur every X seconds from the first check",
                    "    - Examples: 300 (5 minutes), 900 (15 minutes), 3600 (1 hour)",
                    "",
                    "  FORMAT 2 - CRON EXPRESSION:",
                    "    - Format: <seconds> <minute> <hour> <day-of-month> <month> <day-of-week>",
                    "    - Checks occur at fixed times regardless of server restarts",
                    "    - I suggest using this website: https://www.freeformatter.com/cron-expression-generator-quartz.html",
                    "    - ChatGPT is also helpful - use the keyword 'quartz cron format'",
                    "    - Examples:",
                    "      '0 */15 * * * ?' - Every 15 minutes at fixed times (e.g., :00, :15, :30, :45)",
                    "      '0 0 0 * * ?' - Daily at midnight (00:00)",
                    "      '0 0 0 ? * MON' - Weekly on Monday at midnight",
                    "      '0 0 0 1 * ?' - Monthly on the 1st at midnight",
                    "",
                    "check-time-timezone:",
                    "  - Whether to use server timezone or UTC for cron scheduling",
                    "  - Values: 'server' or 'utc'",
                    "  - Only applies to cron expressions, not seconds format",
                    "",
                    "per-player-check:",
                    "  - If true, instead of a single check running for all online players,",
                    "    each player gets their own individual check task using the same",
                    "    check-time-interval, starting when they join and stopping when they leave.",
                    "  - Useful to spread out the check load over time instead of checking",
                    "    every online player at the same instant.",
                    "  - Note: offline-rewards has no effect when this is enabled, since a",
                    "    player's check task only exists while they are online.",
                    "",
                    "verbose:",
                    "  - Enable or disable debug logging in the console for this goal",
                    "",
                    "goal-sound:",
                    "  - The sound played when a player reaches this goal.",
                    "  - A list of available sounds can be found here:",
                    "    https://jd.papermc.io/paper/<VERSION>/org/bukkit/Sound.html",
                    "  - Replace '<VERSION>' with your server's Minecraft version.",
                    "  - N.B. If your current version doesn’t work, use the latest patch of the same major version. ",
                    "    E.g. '1.19' doesn't work, use '1.19.4'.",
                    "",
                    "goal-message:",
                    "  - The message shown to the player when they complete this goal.",
                    "  - Available placeholders:",
                    "    %TIME_REQUIRED% → The time needed to complete the goal.",
                    "    %PLAYER_NAME%   → The player's name.",
                    "    %GOAL_NAME%     → The name of the goal.",
                    "",
                    "requirements.time:",
                    "  - Required playtime (in seconds) for the goal to be completed.",
                    "  - If not set, it defaults to a very large number (intended behavior).",
                    "",
                    "requirements.permissions:",
                    "  - A list of permissions the player must have to complete this goal.",
                    "",
                    "requirements.placeholders:",
                    "  - A list of placeholder conditions that must be met to complete this goal.",
                    "",
                    "rewards.permissions:",
                    "  - Permissions that will be granted to the player when they complete the goal.",
                    "",
                    "rewards.commands:",
                    "  - Commands that will be executed when the player completes the goal.",
                    "  - Available placeholders in commands:",
                    "    PLAYER_NAME → The player's name.",
                    ""
            ));
            config.set("active", active);
            config.set("repeatable", isRepeatable);
            config.set("offline-rewards", offlineRewards);
            config.set("check-time-interval", completionCheckInterval);
            config.set("check-time-timezone", checkTimeTimezone);
            config.set("per-player-check", perPlayerCheck);
            config.set("verbose", verbose);
            config.set("goal-sound", goalSound);
            config.set("goal-message", goalMessage);
            config.set("requirements.time", requirements.getTime());
            config.set("requirements.permissions", requirements.getPermissions());
            config.set("requirements.placeholders", requirements.getPlaceholderConditions());
            config.set("rewards.permissions", rewardPermissions);
            config.set("rewards.commands", rewardCommands);
            config.save(goalFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save goal file for " + name + ": " + e.getMessage());
        }
    }

    public void deleteFile() {
        if (goalFile.exists()) {
            if (!goalFile.delete()) {
                plugin.getLogger().warning("Failed to delete goal file for " + name);
            }
        }
    }

    public void cancelCheckTask() {
        if (completionCheckTask != null && !completionCheckTask.isCancelled()) {
            completionCheckTask.cancel();
        }
        completionCheckTask = null;
        cancelAllPlayerCheckTasks();
    }

    public void restartCompletionCheckTask() {
        cancelCheckTask();
        if (perPlayerCheck) {
            // No global task: give every already-online player their own task
            // (covers plugin reload/goal activation - joins are handled separately)
            for (Player player : Bukkit.getOnlinePlayers()) {
                OnlineUser onlineUser = onlineUsersManager.getOnlineUser(player.getName());
                if (onlineUser != null) {
                    startPlayerCheckTask(onlineUser);
                }
            }
        } else if (useCronExpression) {
            startCronCompletionCheck();
        } else {
            startSecondsCompletionCheck();
        }
    }

    /**
     * Starts (or restarts) this player's individual completion check task.
     * No-op unless the goal is active and per-player-check is enabled.
     */
    public void startPlayerCheckTask(OnlineUser user) {
        if (!active || !perPlayerCheck) return;

        String uuid = user.getUuid();
        cancelPlayerCheckTask(uuid);

        if (useCronExpression) {
            schedulePlayerCronCheck(uuid, new Date());
        } else {
            schedulePlayerIntervalCheck(uuid);
        }
    }

    private void schedulePlayerIntervalCheck(String uuid) {
        long delayInTicks = intervalSeconds * 20L;

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player player = Bukkit.getPlayer(UUID.fromString(uuid));
                if (player == null || !player.isOnline()) {
                    cancelPlayerCheckTask(uuid);
                    return;
                }

                OnlineUser onlineUser = onlineUsersManager.getOnlineUser(player.getName());
                if (onlineUser != null) {
                    checkCompletion(onlineUser);
                }

                if (verbose) {
                    plugin.getLogger().info(String.format(
                            "Goal %s per-player check completed for %s, next check in %s",
                            name, player.getName(), Utils.ticksToFormattedPlaytime(delayInTicks)));
                }
            }
        }.runTaskTimer(plugin, delayInTicks, delayInTicks);

        playerCheckTasks.put(uuid, task);
    }

    private void schedulePlayerCronCheck(String uuid, Date afterDate) {
        Date nextCheck = cronExpression.getNextValidTimeAfter(afterDate);
        long delayInMillis = nextCheck.getTime() - afterDate.getTime();
        long delayInTicks = Math.max(20, delayInMillis / 50);

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                Player player = Bukkit.getPlayer(UUID.fromString(uuid));
                if (player == null || !player.isOnline()) {
                    cancelPlayerCheckTask(uuid);
                    return;
                }

                OnlineUser onlineUser = onlineUsersManager.getOnlineUser(player.getName());
                if (onlineUser != null) {
                    checkCompletion(onlineUser);
                }

                if (verbose) {
                    plugin.getLogger().info(String.format(
                            "Goal %s per-player check completed for %s", name, player.getName()));
                }

                schedulePlayerCronCheck(uuid, nextCheck);
            }
        }.runTaskLater(plugin, delayInTicks);

        playerCheckTasks.put(uuid, task);
    }

    /**
     * Cancels and removes the individual check task for the given player UUID, if any.
     * Safe to call even if the player has no task running (e.g. per-player-check is disabled).
     */
    public void cancelPlayerCheckTask(String uuid) {
        BukkitTask task = playerCheckTasks.remove(uuid);
        if (task != null && !task.isCancelled()) {
            task.cancel();
        }
    }

    private void cancelAllPlayerCheckTasks() {
        for (BukkitTask task : playerCheckTasks.values()) {
            if (task != null && !task.isCancelled()) {
                task.cancel();
            }
        }
        playerCheckTasks.clear();
    }


    private void startSecondsCompletionCheck() {

        long delayInTicks = intervalSeconds * 20L;

        // Set the initial next check time
        nextIntervalCheck = new Date(System.currentTimeMillis() + (intervalSeconds * 1000));

        completionCheckTask = new BukkitRunnable() {
            @Override
            public void run() {

                if(!offlineRewards){
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        OnlineUser onlineUser = onlineUsersManager.getOnlineUser(player.getName());
                        if (onlineUser != null) {
                            checkCompletion(onlineUser);
                        }
                    }

                    nextIntervalCheck = new Date(System.currentTimeMillis() + (intervalSeconds * 1000));

                    if (verbose) {
                        Map<String, Object> scheduleInfo = getNextSchedule();
                        plugin.getLogger().info(String.format("Goal %s check completed, next check will occur in %s on %s",
                                name, scheduleInfo.get("timeRemaining"), scheduleInfo.get("nextCheck")));
                    }
                }else{

                    for (Player player : Bukkit.getOnlinePlayers()) {
                        OnlineUser onlineUser = onlineUsersManager.getOnlineUser(player.getName());
                        if (onlineUser != null) {
                            checkCompletion(onlineUser);
                        }
                    }

                    loadPlayersJoinedDuringTimeWindow(users -> {

                        // Run on main thread — Bukkit API safety
                        Bukkit.getScheduler().runTask(plugin, () -> {

                            for (DBUser user : users) {
                                checkCompletion(user);
                            }

                            nextIntervalCheck = new Date(System.currentTimeMillis() + (intervalSeconds * 1000));

                            if (verbose) {
                                Map<String, Object> scheduleInfo = getNextSchedule();
                                plugin.getLogger().info(String.format(
                                        "Goal %s check completed for %d players, next check in %s on %s",
                                        name,
                                        users.size(),
                                        scheduleInfo.get("timeRemaining"),
                                        scheduleInfo.get("nextCheck")
                                ));
                            }
                        });
                    });
                }
            }
        }.runTaskTimer(plugin, delayInTicks, delayInTicks);
    }

    private void startCronCompletionCheck() {
        Date now = new Date();


        Date oldSchedule = (nextIntervalCheckCron == null || nextIntervalCheckCron.after(now))
                ? now
                : nextIntervalCheckCron;

        nextIntervalCheckCron = cronExpression.getNextValidTimeAfter(oldSchedule);

        long delayInMillis = nextIntervalCheckCron.getTime() - oldSchedule.getTime();

        long delayInTicks = Math.max(20, delayInMillis / 50); // Min 1 second (20 ticks)

        completionCheckTask = new BukkitRunnable() {
            @Override
            public void run() {

                if(!offlineRewards){
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        OnlineUser onlineUser = onlineUsersManager.getOnlineUser(player.getName());
                        if (onlineUser != null) {
                            checkCompletion(onlineUser);
                        }
                    }

                    restartCompletionCheckTask();

                    if (verbose) {
                        Map<String, Object> scheduleInfo = getNextSchedule();
                        plugin.getLogger().info(String.format("Goal %s check completed, next check will occur in %s on %s",
                                name, scheduleInfo.get("timeRemaining"), scheduleInfo.get("nextCheck")));
                    }
                }else{
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        OnlineUser onlineUser = onlineUsersManager.getOnlineUser(player.getName());
                        if (onlineUser != null) {
                            checkCompletion(onlineUser);
                        }
                    }

                    loadPlayersJoinedDuringTimeWindow(users -> {

                        // Run on main thread — Bukkit API safety
                        Bukkit.getScheduler().runTask(plugin, () -> {

                            for (DBUser user : users) {
                                checkCompletion(user);
                            }

                            restartCompletionCheckTask();

                            if (verbose) {
                                Map<String, Object> scheduleInfo = getNextSchedule();
                                plugin.getLogger().info(String.format(
                                        "Goal %s check completed for %d players, next check in %s on %s",
                                        name,
                                        users.size(),
                                        scheduleInfo.get("timeRemaining"),
                                        scheduleInfo.get("nextCheck")
                                ));
                            }
                        });
                    });
                }


            }
        }.runTaskLater(plugin, delayInTicks);
    }

    public void checkCompletion(DBUser user) {
        if (user.hasCompletedGoal(name) && !isRepeatable) {
            return;
        }

        // Run Bukkit API operations on main thread
        Bukkit.getScheduler().runTask(plugin, () -> {

            if (user.isOnline()) {
                Player player = Bukkit.getPlayer(UUID.fromString(user.getUuid()));
                if (player == null) return; // Player went offline

                long playerTime = user.getPlaytime();
                if (getRequirements().checkRequirements(player, playerTime)) {
                    user.markGoalAsCompletedAsync(name, true, () -> {
                        if (verbose) {
                            plugin.getLogger().info(String.format(
                                    "User %s has reached the goal %s",
                                    user.getNickname(),
                                    name)
                            );
                        }

                        processCompletedGoal(user, player);
                    });
                }

            } else {

                OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(UUID.fromString(user.getUuid()));
                if (!offlinePlayer.hasPlayedBefore()) return;

                long playerTime = user.getPlaytime();

                // Check offline requirements asynchronously
                getRequirements().checkRequirementsOffline(offlinePlayer, playerTime)
                        .thenAcceptAsync(requirementsMet -> {
                            if (requirementsMet) {
                                user.markGoalAsCompletedAsync(name, false, () -> {
                                    if (verbose) {
                                        plugin.getLogger().info(String.format(
                                                "Offline user %s has reached the goal %s",
                                                user.getNickname(),
                                                name)
                                        );
                                    }
                                });
                            }
                        }).exceptionally(ex -> {
                            plugin.getLogger().warning("Error checking offline goal completion for "
                                    + offlinePlayer.getName() + ": " + ex.getMessage());
                            return null;
                        });
            }
        });
    }

    protected void processCompletedGoal(DBUser onlineUser, Player player) {
            if (plugin.isPermissionsManagerConfigured()) {
                assignPermissionsForGoal(onlineUser);
            }

            executeCommands(player);
            sendGoalMessage(player);

            playGoalSound(player);
    }

    private void assignPermissionsForGoal(DBUser onlineUser) {
        List<String> permissions = rewardPermissions;
        if (permissions != null && !permissions.isEmpty()) {
            try {
                LuckPermsManager.getInstance(plugin).assignGoalPermissions(onlineUser.getUuid(), this);
            } catch (Exception e) {
                plugin.getLogger().severe(String.format("Failed to assign permissions for goal %s to player %s: %s",
                        name, onlineUser.getNickname(), e.getMessage()));
            }
        }
    }

    private void executeCommands(Player player) {
        List<String> commands = rewardCommands;
        if (commands != null && !commands.isEmpty()) {
            commands.forEach(command -> {
                try {
                    String formattedCommand = formatCommand(command, player);
                    Bukkit.getScheduler().runTask(plugin, () ->
                        Bukkit.getServer().dispatchCommand(Bukkit.getConsoleSender(), formattedCommand)
                    );
                } catch (Exception e) {
                    plugin.getLogger().severe(String.format("Failed to execute command for goal %s: %s",
                            name, e.getMessage()));
                }
            });
        }
    }

    private String formatCommand(String command, Player player) {
        goalMessageReplacements.put("PLAYER_NAME", player.getName());
        return replacePlaceholders(command).replaceFirst("^/", "");
    }

    private void playGoalSound(Player player) {
        try {
            Sound sound = null;

            // Simple direct field access - most efficient when the name matches exactly
            try {
                sound = (Sound) Sound.class.getField(goalSound).get(null);
            } catch (NoSuchFieldException | IllegalAccessException ignored) {}

            if (sound != null) {
                player.playSound(player.getLocation(), sound, 10.0f, 0.0f);
            } else {
                plugin.getLogger().warning(String.format("Could not find sound '%s' for goal '%s'",
                        goalSound, name));
            }
        } catch (Exception e) {
            plugin.getLogger().severe(String.format("Failed to play sound '%s' for goal '%s': %s",
                    goalSound, name, e.getMessage()));
        }
    }

    private void sendGoalMessage(Player player) {
        goalMessageReplacements.put("%PLAYER_NAME%", player.getName());
        goalMessageReplacements.put("%TIME_REQUIRED%",
                getRequirements().getTime() != Long.MAX_VALUE ? Utils.ticksToFormattedPlaytime(requirements.getTime()) : "-");
        goalMessageReplacements.put("%GOAL_NAME%", name);
        player.sendMessage(Utils.parseColors(replacePlaceholders(goalMessage)));
    }

    private String replacePlaceholders(String input) {
        String result = input;
        for (Map.Entry<String, String> entry : goalMessageReplacements.entrySet()) {
            result = result.replace(entry.getKey(), entry.getValue());
        }
        goalMessageReplacements.clear();
        return result;
    }

    public void translateCheckTimeToText() {

        if(useCronExpression){
            try {
                CronParser parser = new CronParser(
                        CronDefinitionBuilder.instanceDefinitionFor(CronType.QUARTZ)
                );

                var cron = parser.parse(this.cronExpression.toString());
                cron.validate();

                CronDescriptor descriptor = CronDescriptor.instance(Locale.ENGLISH);
                this.checkTimeToText = descriptor.describe(cron);

            } catch (Exception e) {
                this.checkTimeToText = "Invalid Quartz cron expression";
            }
        }else{
            this.checkTimeToText = "every " + Utils.ticksToFormattedPlaytime(intervalSeconds*20L);
        }
    }

    public void rename(String newName) {
        File oldFile = this.goalFile;

        // The manager keeps goals in a HashSet hashed by name: take the goal out before its name
        // changes, otherwise it can no longer be found (and removed) afterwards
        boolean registered = goalsManager.getGoals().contains(this);
        if (registered) {
            goalsManager.removeGoal(this);
        }

        this.name = newName;

        File newFile = new File(plugin.getDataFolder() + File.separator + "Goals" + File.separator + newName + ".yml");
        this.goalFile = newFile; // later saves and the deletion must use the new file, not the old one

        try {
            // Create parent directories if they don't exist
            if (!newFile.getParentFile().exists()) {
                newFile.getParentFile().mkdirs();
            }

            // If old file exists, move it to new location
            if (oldFile.exists()) {
                if (!oldFile.renameTo(newFile)) {
                    // If rename fails, try to copy and delete
                    YamlConfiguration config = YamlConfiguration.loadConfiguration(oldFile);
                    config.save(newFile);
                    oldFile.delete();
                }
            }

            // Save to ensure all data is current
            saveToFile();

            // Update the name in the database for all users
            DatabaseHandler.getInstance().getGoalsDAO().updateGoalName(oldFile.getName().replace(".yml", ""), newName);

            oldFile.delete();

        } catch (IOException e) {
            plugin.getLogger().severe("Could not rename goal file from " + oldFile.getName() + " to " + newFile.getName() + ": " + e.getMessage());
        } finally {
            if (registered) {
                goalsManager.addGoal(this);
            }
        }
    }

    // Default values
    private String getDefaultGoalSound() {
        return "ENTITY_PLAYER_LEVELUP";
    }

    private String getDefaultGoalMessage() {
        return "[&6PlayTime&eManager&f]&7 Congratulations &e%PLAYER_NAME%&7 you have completed a new goal!";
    }

    // Basic getters
    public String getName() {
        return name;
    }

    public GoalRewardRequirement getRequirements() {
        return requirements;
    }

    public String getGoalMessage() {
        return goalMessage;
    }

    public String getGoalSound() {
        return goalSound;
    }

    public boolean areOfflineRewardsEnabled(){
        return this.offlineRewards;
    }

    public boolean isPerPlayerCheck(){
        return this.perPlayerCheck;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isVerbose(){
        return verbose;
    }

    public boolean isRepeatable(){ return isRepeatable; }

    public ArrayList<String> getRewardCommands() {
        return rewardCommands;
    }

    public ArrayList<String> getRewardPermissions() {
        return rewardPermissions;
    }

    public Map<String, Object> getNextSchedule() {
        Map<String, Object> scheduleInfo = new HashMap<>();

        if (active && perPlayerCheck) {
            // Each player has their own timer relative to their join time; show a
            // representative estimate computed from now rather than a single shared time.
            Date now = new Date();
            Date nextCheck = useCronExpression
                    ? cronExpression.getNextValidTimeAfter(now)
                    : new Date(now.getTime() + intervalSeconds * 1000);
            long delayInMillis = nextCheck.getTime() - now.getTime();
            long delayInTicks = Math.max(20, delayInMillis / 50);

            scheduleInfo.put("nextCheck", nextCheck);
            scheduleInfo.put("timeRemaining", Utils.ticksToFormattedPlaytime(delayInTicks));
        } else {
            Date nextCheck = useCronExpression ? nextIntervalCheckCron : nextIntervalCheck;

            if (active && nextCheck != null) {
                Date now = new Date();
                long delayInMillis = nextCheck.getTime() - now.getTime();
                long delayInTicks = Math.max(20, delayInMillis / 50);

                scheduleInfo.put("nextCheck", nextCheck);
                scheduleInfo.put("timeRemaining", Utils.ticksToFormattedPlaytime(delayInTicks));
            } else {
                scheduleInfo.put("nextCheck", "-");
                scheduleInfo.put("timeRemaining", "-");

            }
        }
        scheduleInfo.put("timeCheckToText", checkTimeToText);
        return scheduleInfo;
    }

    public File getGoalFile(){
        return goalFile;
    }

    // Setters and modifiers
    public void setTime(long time) {
        this.requirements.setTime(time);
        saveToFile();
    }

    public void setGoalMessage(String goalMessage) {
        this.goalMessage = goalMessage;
        saveToFile();
    }

    public void setGoalSound(String goalSound) {
        this.goalSound = goalSound;
        saveToFile();
    }

    public void setActivation(boolean activation) {

        this.active = activation;

        if(activation){
            restartCompletionCheckTask();
            if(verbose)
                plugin.getLogger().info("Goal "+name+" has been activated");
        }
        else{
            cancelCheckTask();
            if(verbose)
                plugin.getLogger().info("Goal "+name+" has been deactivated");
        }

        saveToFile();
    }

    public void setRepeatable(boolean repeatable){
        this.isRepeatable = repeatable;
        saveToFile();
    }

    public void setOfflineRewardEnabling(boolean activation){
        this.offlineRewards = activation;
        saveToFile();
    }

    public void setPerPlayerCheck(boolean perPlayerCheck){
        this.perPlayerCheck = perPlayerCheck;
        saveToFile();

        if (active) {
            restartCompletionCheckTask();
        }
    }

    public boolean setCheckTime(String checkTime){
        try {
            parseCheckTimeInterval(checkTime);

            if ("utc".equalsIgnoreCase(checkTimeTimezone)) {
                this.timezone = TimeZone.getTimeZone("UTC");
            } else {
                this.timezone = TimeZone.getDefault();
            }

            if (useCronExpression && cronExpression != null) {
                this.cronExpression.setTimeZone(timezone);
            }

            this.completionCheckInterval = checkTime;
            saveToFile();

            if (active) {
                restartCompletionCheckTask();
            }

            return true;
        } catch(Exception e) {
            return false;
        }
    }

    public void addCommand(String command) {
        rewardCommands.add(command);
        saveToFile();
    }

    public void removeCommand(String command) {
        rewardCommands.remove(command);
        saveToFile();
    }

    public void addPermission(String permission) {
        rewardPermissions.add(permission);
        saveToFile();
    }

    public void removePermission(String permission) {
        rewardPermissions.remove(permission);
        saveToFile();
    }

    public void addRequirementPermission(String permission) {
        requirements.addPermission(permission);
        saveToFile();
    }

    public void removeRequirementPermission(String permission) {
        requirements.removePermission(permission);
        saveToFile();
    }

    public void addPlaceholderCondition(String condition) {
        requirements.addPlaceholderCondition(condition);
        saveToFile();
    }

    public void removePlaceholderCondition(String condition) {
        requirements.removePlaceholderCondition(condition);
        saveToFile();
    }

    public void clearPlaceholderConditions(){
        getRequirements().getPlaceholderConditions().clear();
        saveToFile();
    }

    public void clearRequirementPermissions(){
        getRequirements().getPermissions().clear();
        saveToFile();
    }

    public void kill(boolean update) {
        goalsManager.removeGoal(this);
        cancelCheckTask();
        deleteFile();

        if(!update)
            DBUsersManager.getInstance().removeGoalFromAllUsers(name);

    }

    // New getter methods for the dual time support
    public boolean isUsingCronExpression() {
        return useCronExpression;
    }

    public long getIntervalSeconds() {
        return intervalSeconds;
    }

    public String getCompletionCheckInterval() {
        return completionCheckInterval;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Goal goal = (Goal) o;
        return Objects.equals(name, goal.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name);
    }

    @Override
    public String toString() {
        return "Goal{" +
                "name='" + name + '\'' +
                ", time=" + requirements.getTime() +
                ", active=" + active +
                ", requirementPermissions=" + requirements.getPermissions().size() +
                ", placeholderConditions=" + requirements.getPlaceholderConditions().size() +
                ", rewardPermissions=" + rewardPermissions.size() +
                ", commands=" + rewardCommands.size() +
                ", message='" + goalMessage + '\'' +
                ", sound='" + goalSound + '\'' +
                ", checkMode=" + (useCronExpression ? "cron" : "interval") +
                ", checkValue=" + (useCronExpression ? completionCheckInterval : intervalSeconds + "s") +
                ", perPlayerCheck=" + perPlayerCheck +
                '}';
    }
}