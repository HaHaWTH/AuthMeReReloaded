package fr.xephi.authme.listener;

import fr.xephi.authme.events.LoginEvent;
import fr.xephi.authme.service.oauth.OauthService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import javax.inject.Inject;

/**
 * Asks an already registered player to bind OAuth after a password login when OAuth is forced.
 */
public class OauthForcedBindListener implements Listener {

    @Inject
    private OauthService oauthService;

    OauthForcedBindListener() {
    }

    @EventHandler
    public void onLogin(LoginEvent event) {
        oauthService.promptForcedBind(event.getPlayer());
    }
}
