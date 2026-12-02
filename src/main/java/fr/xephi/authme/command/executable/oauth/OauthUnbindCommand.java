package fr.xephi.authme.command.executable.oauth;

import fr.xephi.authme.command.PlayerCommand;
import fr.xephi.authme.service.oauth.OauthService;
import org.bukkit.entity.Player;

import javax.inject.Inject;
import java.util.List;

/**
 * Removes the current player's OAuth binding and restores password login.
 */
public class OauthUnbindCommand extends PlayerCommand {

    @Inject
    private OauthService oauthService;

    @Override
    protected void runCommand(Player player, List<String> arguments) {
        oauthService.unbind(player);
    }
}
