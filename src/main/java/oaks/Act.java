package oaks;

import java.util.List;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

/** What Cinematics needs from the scenes' code, so that a newer one can take its place. */
public interface Act extends Listener {
    /** Listens from here on. After load(). */
    void open();

    /** Scenes and settings again, with the same code. Scenes that are running go on as they were. */
    void load();

    /** Ends every scene and leaves nothing behind. */
    void close();

    boolean command(CommandSender sender, String[] args);

    List<String> complete(CommandSender sender, String[] args);

    /** Starts a scene for a player; false if it cannot be now. "after" runs once they have control again, also if it was cut short. */
    boolean play(Player p, String scene, Runnable after);

    boolean playing(Player p);
}
