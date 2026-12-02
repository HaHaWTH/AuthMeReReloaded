package fr.xephi.authme.command.executable.authme;

import fr.xephi.authme.ConsoleLogger;
import fr.xephi.authme.command.ExecutableCommand;
import fr.xephi.authme.data.auth.PlayerAuth;
import fr.xephi.authme.datasource.DataSource;
import fr.xephi.authme.message.MessageKey;
import fr.xephi.authme.message.Messages;
import fr.xephi.authme.output.ConsoleLoggerFactory;
import fr.xephi.authme.service.BukkitService;
import fr.xephi.authme.service.oauth.OauthService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import javax.inject.Inject;
import java.util.List;

/**
 * Removes the OAuth binding of a player so the account can use its password again.
 */
public class OauthUnbindAdminCommand implements ExecutableCommand {

    private final ConsoleLogger logger = ConsoleLoggerFactory.get(OauthUnbindAdminCommand.class);

    @Inject
    private DataSource dataSource;

    @Inject
    private Messages messages;

    @Inject
    private BukkitService bukkitService;

    @Inject
    private OauthService oauthService;

    @Override
    public void executeCommand(CommandSender sender, List<String> arguments) {
        String playerName = arguments.get(0);
        PlayerAuth auth = dataSource.getAuth(playerName);
        if (auth == null) {
            messages.send(sender, MessageKey.UNKNOWN_USER);
            return;
        }
        if (!auth.hasOauthSubject()) {
            messages.send(sender, MessageKey.OAUTH_ADMIN_NOT_BOUND, playerName);
            return;
        }
        if (!oauthService.unbind(auth.getNickname())) {
            messages.send(sender, MessageKey.ERROR);
            return;
        }
        messages.send(sender, MessageKey.OAUTH_ADMIN_UNBOUND, playerName);
        logger.info(sender.getName() + " removed the OAuth binding for '" + playerName + "'");
        Player onlinePlayer = bukkitService.getPlayerExact(auth.getRealName());
        if (onlinePlayer != null) {
            messages.send(onlinePlayer, MessageKey.OAUTH_UNBOUND);
        }
    }
}
