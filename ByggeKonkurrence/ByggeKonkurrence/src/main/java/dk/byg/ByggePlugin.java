package dk.byg;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class ByggePlugin extends JavaPlugin {

    private PlotManager plots;
    private GameManager game;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        plots = new PlotManager(this);
        game = new GameManager(this, plots);

        ByggCommand command = new ByggCommand(game, plots);
        PluginCommand pc = getCommand("byg");
        if (pc != null) {
            pc.setExecutor(command);
            pc.setTabCompleter(command);
        }

        getServer().getPluginManager().registerEvents(new GameListener(this, game, plots), this);

        // Hvis pluginet reloades mens spillere er online
        for (Player p : Bukkit.getOnlinePlayers()) {
            game.handleJoin(p);
        }
    }

    @Override
    public void onDisable() {
        if (game != null) game.shutdown();
        if (plots != null) plots.save();
    }
}
