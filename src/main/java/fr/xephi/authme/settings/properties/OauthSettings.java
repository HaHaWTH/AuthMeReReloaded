package fr.xephi.authme.settings.properties;

import ch.jalu.configme.Comment;
import ch.jalu.configme.SettingsHolder;
import ch.jalu.configme.properties.Property;

import static ch.jalu.configme.properties.PropertyInitializer.newProperty;

/**
 * Optional or required OAuth 2.0 login.
 */
public final class OauthSettings implements SettingsHolder {

    @Comment({
        "OAuth 2.0 login.",
        "false: disabled.",
        "true: optional. Players may bind an account. Unbound accounts keep using a password.",
        "forced: new players register with OAuth. Existing accounts still log in with a password,",
        "then must bind OAuth. The next login uses OAuth instead of the password.",
        "A new OAuth registration uses the player's Minecraft name as the account name."
    })
    public static final Property<OauthMode> ENABLED =
        new OauthModeProperty("OAuth.enabled", OauthMode.DISABLED);

    @Comment("Name shown to players, for example Discord, GitHub or a company account.")
    public static final Property<String> PROVIDER_NAME =
        newProperty("OAuth.providerName", "OAuth");

    @Comment("OAuth 2.0 client id from the identity provider.")
    public static final Property<String> CLIENT_ID =
        newProperty("OAuth.clientId", "");

    @Comment("OAuth 2.0 client secret. This stays on the server and is never sent to players.")
    public static final Property<String> CLIENT_SECRET =
        newProperty("OAuth.clientSecret", "");

    @Comment("Authorization endpoint. The player's browser is sent here.")
    public static final Property<String> AUTHORIZATION_URL =
        newProperty("OAuth.authorizationUrl", "");

    @Comment("Token endpoint. The server exchanges the authorization code here.")
    public static final Property<String> TOKEN_URL =
        newProperty("OAuth.tokenUrl", "");

    @Comment("UserInfo endpoint. The plugin reads the account id from this JSON response.")
    public static final Property<String> USER_INFO_URL =
        newProperty("OAuth.userInfoUrl", "");

    @Comment({
        "JSON field that uniquely identifies the OAuth account.",
        "OpenID Connect uses sub. Some providers use id or name. Dotted paths such as data.id are allowed.",
        "This value is what gets bound to the Minecraft account."
    })
    public static final Property<String> USER_ID_FIELD =
        newProperty("OAuth.userIdField", "sub");

    @Comment("Space-separated scopes. Include openid for an OpenID Connect provider.")
    public static final Property<String> SCOPES =
        newProperty("OAuth.scopes", "openid");

    @Comment({
        "Redirect URI registered at the provider.",
        "Its path is the local callback path, for example http://play.example.com:8765/callback.",
        "The host in this URL is what the player's browser opens. It does not have to be the bind address."
    })
    public static final Property<String> REDIRECT_URL =
        newProperty("OAuth.redirectUrl", "http://127.0.0.1:8765/callback");

    @Comment("Local address the callback server binds to. Use 0.0.0.0 when players connect from other machines.")
    public static final Property<String> CALLBACK_HOST =
        newProperty("OAuth.callbackHost", "0.0.0.0");

    @Comment("Local port of the callback server. Open this port in the firewall if players log in remotely.")
    public static final Property<Integer> CALLBACK_PORT =
        newProperty("OAuth.callbackPort", 8765);

    @Comment({
        "Send a PKCE S256 challenge with the authorization request.",
        "Leave this enabled unless the provider rejects code_challenge."
    })
    public static final Property<Boolean> USE_PKCE =
        newProperty("OAuth.usePkce", true);

    @Comment("Seconds the player has to finish the browser login.")
    public static final Property<Integer> TIMEOUT_SECONDS =
        newProperty("OAuth.timeoutSeconds", 180);

    private OauthSettings() {
    }
}
