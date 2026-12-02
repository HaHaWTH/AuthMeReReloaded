package fr.xephi.authme.command.executable.oauth;

import fr.xephi.authme.command.PlayerCommand;
import fr.xephi.authme.service.oauth.OauthService;
import org.bukkit.entity.Player;

import javax.inject.Inject;
import java.util.List;

/**
 * Registers the current player through OAuth. The account name is the Minecraft name.
 */
public class OauthRegisterCommand extends PlayerCommand {

    @Inject
    private OauthService oauthService;

    @Override
    protected void runCommand(Player player, List<String> arguments) {
        oauthService.beginRegister(player);
    }
}
