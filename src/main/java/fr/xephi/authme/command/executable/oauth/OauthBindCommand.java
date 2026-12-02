package fr.xephi.authme.command.executable.oauth;

import fr.xephi.authme.command.PlayerCommand;
import fr.xephi.authme.service.oauth.OauthService;
import org.bukkit.entity.Player;

import javax.inject.Inject;
import java.util.List;

/**
 * Binds the logged-in player's account to an OAuth account.
 */
public class OauthBindCommand extends PlayerCommand {

    @Inject
    private OauthService oauthService;

    @Override
    protected void runCommand(Player player, List<String> arguments) {
        oauthService.beginBind(player);
    }
}
