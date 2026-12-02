package fr.xephi.authme.service.oauth;

import fr.xephi.authme.ConsoleLogger;
import fr.xephi.authme.data.auth.PlayerAuth;
import fr.xephi.authme.data.auth.PlayerCache;
import fr.xephi.authme.datasource.DataSource;
import fr.xephi.authme.initialization.HasCleanup;
import fr.xephi.authme.initialization.Reloadable;
import fr.xephi.authme.message.MessageKey;
import fr.xephi.authme.message.Messages;
import fr.xephi.authme.output.ConsoleLoggerFactory;
import fr.xephi.authme.permission.PlayerStatePermission;
import fr.xephi.authme.data.captcha.RegistrationCaptchaManager;
import fr.xephi.authme.process.SyncProcessManager;
import fr.xephi.authme.process.login.AsynchronousLogin;
import fr.xephi.authme.security.PasswordSecurity;
import fr.xephi.authme.security.crypts.HashedPassword;
import fr.xephi.authme.service.BukkitService;
import fr.xephi.authme.service.CommonService;
import fr.xephi.authme.settings.Settings;
import fr.xephi.authme.settings.properties.OauthMode;
import fr.xephi.authme.settings.properties.OauthSettings;
import fr.xephi.authme.settings.properties.RegistrationSettings;
import fr.xephi.authme.settings.properties.RestrictionSettings;
import fr.xephi.authme.util.InternetProtocolUtils;
import fr.xephi.authme.util.PlayerUtils;
import fr.xephi.authme.events.AuthMeAsyncPreRegisterEvent;
import org.bukkit.entity.Player;

import javax.annotation.PostConstruct;
import javax.inject.Inject;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Binds an optional OAuth account and logs bound players in with the authorization code flow.
 */
public class OauthService implements Reloadable, HasCleanup {

    private static final int MINIMUM_TIMEOUT_SECONDS = 30;

    private final ConsoleLogger logger = ConsoleLoggerFactory.get(OauthService.class);
    private final Map<String, PendingAttempt> attemptsByState = new ConcurrentHashMap<>();
    private final Map<String, String> stateByPlayer = new ConcurrentHashMap<>();
    private final Object serverLock = new Object();

    @Inject
    private Settings settings;
    @Inject
    private DataSource dataSource;
    @Inject
    private PlayerCache playerCache;
    @Inject
    private Messages messages;
    @Inject
    private BukkitService bukkitService;
    @Inject
    private AsynchronousLogin asynchronousLogin;

    @Inject
    private CommonService commonService;

    @Inject
    private PasswordSecurity passwordSecurity;

    @Inject
    private SyncProcessManager syncProcessManager;

    @Inject
    private RegistrationCaptchaManager registrationCaptchaManager;

    private OauthClient client;
    private OauthCallbackServer callbackServer;

    OauthService() {
    }

    @PostConstruct
    @Override
    public void reload() {
        if (client == null) {
            client = new OauthClient(settings);
        }
        synchronized (serverLock) {
            stopServer();
            if (!isEnabled()) {
                return;
            }
            if (!client.isConfigured()) {
                logger.warning("OAuth login is enabled, but the client id, secret, or endpoint URLs are incomplete.");
                return;
            }
            int port = settings.getProperty(OauthSettings.CALLBACK_PORT);
            if (port < 1 || port > 65535) {
                logger.warning("OAuth callback port must be between 1 and 65535.");
                return;
            }
            String host = settings.getProperty(OauthSettings.CALLBACK_HOST).trim();
            if (host.isEmpty()) {
                host = "0.0.0.0";
            }
            try {
                String path = client.callbackPath();
                callbackServer = OauthCallbackServer.start(host, port, path, this::handleCallback);
                logger.info("OAuth callback listening on " + host + ":" + port + path);
            } catch (IOException ex) {
                logger.logException("Could not start the OAuth callback server", ex);
            }
        }
    }

    /**
     * Stops the callback server. Called when the plugin disables.
     */
    public void stop() {
        synchronized (serverLock) {
            stopServer();
        }
    }

    public boolean isEnabled() {
        return getMode().isEnabled();
    }

    public boolean isForced() {
        return getMode().isForced();
    }

    public OauthMode getMode() {
        return settings.getProperty(OauthSettings.ENABLED);
    }

    public String getProviderName() {
        String name = settings.getProperty(OauthSettings.PROVIDER_NAME);
        if (name == null || name.isBlank()) {
            return "OAuth";
        }
        return name.replace('\r', ' ').replace('\n', ' ').trim();
    }

    /**
     * @param auth the account to test, may be null
     * @return true when OAuth is enabled and this account has a bound subject
     */
    public boolean isLoginRequired(PlayerAuth auth) {
        return isEnabled() && auth != null && auth.hasOauthSubject();
    }

    /**
     * @param name the player name
     * @return true when OAuth is enabled and the stored account has a bound subject
     */
    public boolean isLoginRequired(String name) {
        if (!isEnabled() || name == null) {
            return false;
        }
        return isLoginRequired(dataSource.getAuth(name));
    }

    /**
     * Starts the browser login for an account that is already bound.
     *
     * @param player the player who needs to log in
     */
    public void beginLogin(Player player) {
        if (!isEnabled()) {
            messages.send(player, MessageKey.USAGE_LOGIN);
            return;
        }
        String name = player.getName().toLowerCase(Locale.ROOT);
        if (playerCache.isAuthenticated(name)) {
            messages.send(player, MessageKey.ALREADY_LOGGED_IN_ERROR);
            return;
        }
        PlayerAuth auth = dataSource.getAuth(name);
        if (auth == null) {
            if (isForced()) {
                beginRegister(player);
            } else {
                messages.send(player, MessageKey.UNKNOWN_USER);
            }
            return;
        }
        if (!auth.hasOauthSubject()) {
            messages.send(player, MessageKey.OAUTH_NOT_BOUND);
            return;
        }
        begin(player, Purpose.LOGIN);
    }

    /**
     * Registers the current Minecraft account through OAuth.
     * The stored username is the player's game name.
     *
     * @param player the player to register
     */
    public void beginRegister(Player player) {
        if (!isEnabled()) {
            messages.send(player, MessageKey.OAUTH_DISABLED);
            return;
        }
        String name = player.getName().toLowerCase(Locale.ROOT);
        if (playerCache.isAuthenticated(name)) {
            messages.send(player, MessageKey.ALREADY_LOGGED_IN_ERROR);
            return;
        }
        if (registrationCaptchaManager.isCaptchaRequired(name)) {
            String code = registrationCaptchaManager.getCaptchaCodeOrGenerateNew(name);
            messages.send(player, MessageKey.CAPTCHA_FOR_REGISTRATION_REQUIRED, code);
            return;
        }
        if (dataSource.isAuthAvailable(name)) {
            PlayerAuth auth = dataSource.getAuth(name);
            if (auth != null && auth.hasOauthSubject()) {
                messages.send(player, MessageKey.NAME_ALREADY_REGISTERED);
                begin(player, Purpose.LOGIN);
            } else {
                messages.send(player, MessageKey.NAME_ALREADY_REGISTERED);
            }
            return;
        }
        begin(player, Purpose.REGISTER);
    }

    /**
     * Starts a bind while the player is already logged in with a password.
     *
     * @param player the authenticated player
     */
    public void beginBind(Player player) {
        if (!prepareBoundAction(player)) {
            return;
        }
        String name = player.getName().toLowerCase(Locale.ROOT);
        PlayerAuth auth = playerCache.getAuth(name);
        if (auth != null && auth.hasOauthSubject()) {
            messages.send(player, MessageKey.OAUTH_ALREADY_BOUND, getProviderName());
            return;
        }
        begin(player, Purpose.BIND);
    }

    /**
     * Removes the binding so the account uses its password again.
     *
     * @param player the authenticated player
     */
    public void unbind(Player player) {
        if (!prepareBoundAction(player)) {
            return;
        }
        if (isForced()) {
            messages.send(player, MessageKey.OAUTH_UNBIND_FORBIDDEN);
            return;
        }
        String name = player.getName().toLowerCase(Locale.ROOT);
        PlayerAuth auth = playerCache.getAuth(name);
        if (auth == null || !auth.hasOauthSubject()) {
            messages.send(player, MessageKey.OAUTH_NOT_BOUND);
            return;
        }
        if (!clearSubject(name)) {
            messages.send(player, MessageKey.ERROR);
            return;
        }
        messages.send(player, MessageKey.OAUTH_UNBOUND);
    }

    /**
     * After a password login in forced mode, ask the player to bind OAuth.
     * The binding takes effect on the next login.
     *
     * @param player the player who just logged in
     */
    public void promptForcedBind(Player player) {
        if (!isForced() || player == null) {
            return;
        }
        String name = player.getName().toLowerCase(Locale.ROOT);
        PlayerAuth auth = playerCache.getAuth(name);
        if (auth == null) {
            auth = dataSource.getAuth(name);
        }
        if (auth == null || auth.hasOauthSubject()) {
            return;
        }
        messages.send(player, MessageKey.OAUTH_FORCED_BIND, getProviderName());
        beginBind(player);
    }

    /**
     * Removes another player's binding.
     *
     * @param name the account name
     * @return true when a binding was removed
     */
    public boolean unbind(String name) {
        PlayerAuth auth = dataSource.getAuth(name);
        if (auth == null || !auth.hasOauthSubject()) {
            return false;
        }
        return clearSubject(auth.getNickname());
    }

    @Override
    public void performCleanup() {
        long now = System.currentTimeMillis();
        Iterator<PendingAttempt> attempts = attemptsByState.values().iterator();
        while (attempts.hasNext()) {
            PendingAttempt attempt = attempts.next();
            if (attempt.expiresAt >= now) {
                continue;
            }
            attempts.remove();
            stateByPlayer.remove(attempt.nameKey, attempt.state);
            Player player = bukkitService.getPlayerExact(attempt.playerName);
            if (player != null && player.isOnline()) {
                bukkitService.scheduleSyncTaskFromOptionallyAsyncTask(
                    () -> messages.send(player, MessageKey.OAUTH_TIMEOUT));
            }
        }
    }

    private boolean prepareBoundAction(Player player) {
        if (!isEnabled()) {
            messages.send(player, MessageKey.OAUTH_DISABLED);
            return false;
        }
        String name = player.getName().toLowerCase(Locale.ROOT);
        if (!playerCache.isAuthenticated(name)) {
            messages.send(player, MessageKey.NOT_LOGGED_IN);
            return false;
        }
        return true;
    }

    private void begin(Player player, Purpose purpose) {
        if (!client.isConfigured() || callbackServer == null) {
            messages.send(player, MessageKey.OAUTH_NOT_CONFIGURED);
            return;
        }
        String state = client.newSecret();
        String verifier = client.newSecret();
        String url;
        try {
            url = client.authorizationUrl(state, verifier);
        } catch (IllegalArgumentException ex) {
            messages.send(player, MessageKey.OAUTH_NOT_CONFIGURED);
            return;
        }
        long expiresAt = System.currentTimeMillis() + timeoutMillis();
        PendingAttempt attempt = new PendingAttempt(
            state, verifier, player.getName(), player.getUniqueId(), purpose, expiresAt);
        String previous = stateByPlayer.put(attempt.nameKey, state);
        if (previous != null) {
            attemptsByState.remove(previous);
        }
        attemptsByState.put(state, attempt);
        messages.send(player, MessageKey.OAUTH_OPEN_LINK, getProviderName(), url);
    }

    private OauthCallbackServer.Page handleCallback(String code, String state, String error) {
        PendingAttempt attempt = state == null ? null : attemptsByState.remove(state);
        if (attempt == null || attempt.expiresAt < System.currentTimeMillis()) {
            return page(400, "This login link is invalid or has expired.");
        }
        stateByPlayer.remove(attempt.nameKey, state);
        if (error != null || code == null || code.isBlank()) {
            tell(attempt, MessageKey.OAUTH_FAILED);
            return page(400, "The provider did not authorize this login.");
        }
        String subject;
        try {
            subject = client.fetchSubject(code, attempt.codeVerifier);
        } catch (OauthRequestException ex) {
            logger.warning(ex.getMessage());
            tell(attempt, MessageKey.OAUTH_FAILED);
            return page(502, "The login could not be completed. Return to the server and try again.");
        }
        return finish(attempt, subject);
    }

    private OauthCallbackServer.Page finish(PendingAttempt attempt, String subject) {
        Player player = bukkitService.getPlayerExact(attempt.playerName);
        if (player == null || !player.isOnline() || !attempt.playerId.equals(player.getUniqueId())) {
            return page(409, "The Minecraft player is no longer online.");
        }
        if (attempt.purpose == Purpose.BIND) {
            return finishBind(player, attempt.nameKey, subject);
        }
        if (attempt.purpose == Purpose.REGISTER) {
            return finishRegister(player, subject);
        }
        if (attempt.purpose == Purpose.CLAIM) {
            return finishClaim(player, attempt.nameKey, subject);
        }
        return finishLogin(player, attempt.nameKey, subject);
    }

    private OauthCallbackServer.Page finishBind(Player player, String name, String subject) {
        if (!playerCache.isAuthenticated(name)) {
            tell(player, MessageKey.NOT_LOGGED_IN);
            return page(409, "Log in with your password before binding.");
        }
        String owner = dataSource.getPlayerNameByOauthSubject(subject);
        if (owner != null && !owner.equalsIgnoreCase(name)) {
            tell(player, MessageKey.OAUTH_ALREADY_LINKED);
            return page(409, "This OAuth account is already bound to another player.");
        }
        if (!saveSubject(name, subject)) {
            tell(player, MessageKey.OAUTH_FAILED);
            return page(500, "The account could not be saved.");
        }
        tell(player, MessageKey.OAUTH_BIND_SUCCESS, getProviderName());
        return page(200, "Bound. You can close this page. Future logins use OAuth instead of your password.");
    }

    private OauthCallbackServer.Page finishLogin(Player player, String name, String subject) {
        PlayerAuth auth = dataSource.getAuth(name);
        if (auth == null || !subject.equals(auth.getOauthSubject())) {
            tell(player, MessageKey.OAUTH_ACCOUNT_MISMATCH, getProviderName());
            return page(403, "This OAuth account is not bound to the Minecraft account.");
        }
        bukkitService.runTaskOptionallyAsync(() -> asynchronousLogin.continueLoginAfterOauth(player, auth));
        return page(200, "Login received. You can close this page and return to the server.");
    }

    private OauthCallbackServer.Page finishRegister(Player player, String subject) {
        String name = player.getName().toLowerCase(Locale.ROOT);
        if (!commonService.getProperty(RegistrationSettings.IS_ENABLED)) {
            tell(player, MessageKey.REGISTRATION_DISABLED);
            return page(403, "Registration is disabled.");
        }
        if (dataSource.isAuthAvailable(name)) {
            tell(player, MessageKey.NAME_ALREADY_REGISTERED);
            return page(409, "This Minecraft name is already registered.");
        }
        if (!isPlayerIpAllowedToRegister(player)) {
            return page(403, "This address has registered too many accounts.");
        }
        String owner = dataSource.getPlayerNameByOauthSubject(subject);
        if (owner != null) {
            tell(player, MessageKey.OAUTH_ALREADY_LINKED);
            return page(409, "This OAuth account is already bound to another player.");
        }
        AuthMeAsyncPreRegisterEvent event = bukkitService.createAndCallEvent(
            isAsync -> new AuthMeAsyncPreRegisterEvent(player, isAsync));
        if (!event.canRegister()) {
            tell(player, MessageKey.OAUTH_FAILED);
            return page(403, "Registration was cancelled.");
        }
        HashedPassword password = passwordSecurity.computeHash(client.newSecret(), player.getName());
        PlayerAuth auth = PlayerAuth.builder()
            .name(name)
            .realName(player.getName())
            .password(password)
            .oauthSubject(subject)
            .registrationIp(PlayerUtils.getPlayerIp(player))
            .registrationDate(System.currentTimeMillis())
            .uuid(player.getUniqueId())
            .build();
        if (!dataSource.saveAuth(auth) || !dataSource.setOauthSubject(name, subject)) {
            tell(player, MessageKey.ERROR);
            return page(500, "The account could not be saved.");
        }
        scheduleRegisterFollowUp(player, auth);
        return page(200, "Registered. The account name is your Minecraft name. You can close this page.");
    }

    private OauthCallbackServer.Page finishClaim(Player player, String name, String subject) {
        if (!isForced()) {
            tell(player, MessageKey.OAUTH_FAILED);
            return page(403, "OAuth is not required for this account.");
        }
        PlayerAuth auth = dataSource.getAuth(name);
        if (auth == null) {
            return finishRegister(player, subject);
        }
        if (auth.hasOauthSubject() && !subject.equals(auth.getOauthSubject())) {
            tell(player, MessageKey.OAUTH_ACCOUNT_MISMATCH, getProviderName());
            return page(403, "This OAuth account is not bound to the Minecraft account.");
        }
        String owner = dataSource.getPlayerNameByOauthSubject(subject);
        if (owner != null && !owner.equalsIgnoreCase(name)) {
            tell(player, MessageKey.OAUTH_ALREADY_LINKED);
            return page(409, "This OAuth account is already bound to another player.");
        }
        if (!auth.hasOauthSubject() && !saveSubject(name, subject)) {
            tell(player, MessageKey.OAUTH_FAILED);
            return page(500, "The account could not be saved.");
        }
        auth.setOauthSubject(subject);
        bukkitService.runTaskOptionallyAsync(() -> asynchronousLogin.continueLoginAfterOauth(player, auth));
        return page(200, "Bound to your Minecraft name. You can close this page.");
    }

    private void scheduleRegisterFollowUp(Player player, PlayerAuth auth) {
        bukkitService.scheduleSyncTaskFromOptionallyAsyncTask(() -> {
            syncProcessManager.processSyncPasswordRegister(player);
            boolean kickAfterRegister = commonService.getProperty(RegistrationSettings.FORCE_KICK_AFTER_REGISTER);
            boolean requireAnotherLogin = commonService.getProperty(RegistrationSettings.FORCE_LOGIN_AFTER_REGISTER);
            if (!kickAfterRegister && !requireAnotherLogin) {
                bukkitService.runTaskOptionallyAsync(() -> asynchronousLogin.continueLoginAfterOauth(player, auth));
            }
        });
    }

    private boolean isPlayerIpAllowedToRegister(Player player) {
        int maxRegPerIp = commonService.getProperty(RestrictionSettings.MAX_REGISTRATION_PER_IP);
        String ip = PlayerUtils.getPlayerIp(player);
        if (maxRegPerIp > 0
            && !InternetProtocolUtils.isLoopbackAddress(ip)
            && !commonService.hasPermission(player, PlayerStatePermission.ALLOW_MULTIPLE_ACCOUNTS)) {
            List<String> otherAccounts = dataSource.getAllAuthsByIp(ip);
            if (otherAccounts.size() >= maxRegPerIp) {
                messages.send(player, MessageKey.MAX_REGISTER_EXCEEDED,
                    Integer.toString(maxRegPerIp),
                    Integer.toString(otherAccounts.size()),
                    String.join(", ", otherAccounts));
                return false;
            }
        }
        return true;
    }

    private boolean saveSubject(String name, String subject) {
        if (!dataSource.setOauthSubject(name, subject)) {
            return false;
        }
        PlayerAuth cached = playerCache.getAuth(name);
        if (cached != null) {
            cached.setOauthSubject(subject);
        }
        return true;
    }

    private boolean clearSubject(String name) {
        if (!dataSource.setOauthSubject(name, null)) {
            return false;
        }
        PlayerAuth cached = playerCache.getAuth(name);
        if (cached != null) {
            cached.setOauthSubject(null);
        }
        return true;
    }

    private void tell(PendingAttempt attempt, MessageKey key, String... replacements) {
        Player player = bukkitService.getPlayerExact(attempt.playerName);
        if (player != null && player.isOnline()) {
            tell(player, key, replacements);
        }
    }

    private void tell(Player player, MessageKey key, String... replacements) {
        bukkitService.scheduleSyncTaskFromOptionallyAsyncTask(() -> {
            if (replacements.length == 0) {
                messages.send(player, key);
            } else {
                messages.send(player, key, replacements);
            }
        });
    }

    private long timeoutMillis() {
        int seconds = Math.max(MINIMUM_TIMEOUT_SECONDS, settings.getProperty(OauthSettings.TIMEOUT_SECONDS));
        return seconds * 1000L;
    }

    private void stopServer() {
        if (callbackServer != null) {
            callbackServer.stop();
            callbackServer = null;
        }
    }

    private static OauthCallbackServer.Page page(int status, String body) {
        return new OauthCallbackServer.Page(status, body);
    }

    private static final class PendingAttempt {
        private final String state;
        private final String codeVerifier;
        private final String playerName;
        private final String nameKey;
        private final UUID playerId;
        private final Purpose purpose;
        private final long expiresAt;

        PendingAttempt(String state, String codeVerifier, String playerName, UUID playerId,
                       Purpose purpose, long expiresAt) {
            this.state = state;
            this.codeVerifier = codeVerifier;
            this.playerName = playerName;
            this.nameKey = playerName.toLowerCase(Locale.ROOT);
            this.playerId = playerId;
            this.purpose = purpose;
            this.expiresAt = expiresAt;
        }
    }

    private enum Purpose {
        /** Log in an account that is already bound. */
        LOGIN,
        /** Attach OAuth to the account the player is already logged into. */
        BIND,
        /** Create an account whose name is the player's Minecraft name. */
        REGISTER,
        /** Attach OAuth to an existing unbound account, then log in. Forced mode only. */
        CLAIM
    }
}
