package fr.xephi.authme.command.executable.login;

import fr.xephi.authme.command.PlayerCommand;
import fr.xephi.authme.message.MessageKey;
import fr.xephi.authme.message.Messages;
import fr.xephi.authme.process.Management;
import fr.xephi.authme.service.oauth.OauthService;
import org.bukkit.entity.Player;

import javax.inject.Inject;
import java.util.List;

/**
 * Login command.
 */
public class LoginCommand extends PlayerCommand {

    @Inject
    private Management management;

    @Inject
    private OauthService oauthService;

    @Inject
    private Messages messages;

    @Override
    public void runCommand(Player player, List<String> arguments) {
        if (arguments.isEmpty()) {
            if (!oauthService.isEnabled()) {
                messages.send(player, MessageKey.USAGE_LOGIN);
                return;
            }
            oauthService.beginLogin(player);
            return;
        }
        management.performLogin(player, arguments.get(0));
    }

    @Override
    public MessageKey getArgumentsMismatchMessage() {
        return MessageKey.USAGE_LOGIN;
    }

    @Override
    protected String getAlternativeCommand() {
        return "/authme forcelogin <player>";
    }
}
