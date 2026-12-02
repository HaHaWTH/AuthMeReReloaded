package fr.xephi.authme.service.oauth;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.xephi.authme.settings.Settings;
import fr.xephi.authme.settings.properties.OauthSettings;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

/**
 * Authorization-code client for one configured OAuth 2.0 provider.
 */
final class OauthClient {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final int SUBJECT_LENGTH_LIMIT = 255;

    private final Settings settings;
    private final SecureRandom random = new SecureRandom();
    private final HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(REQUEST_TIMEOUT)
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    OauthClient(Settings settings) {
        this.settings = settings;
    }

    boolean isConfigured() {
        return isHttpUrl(settings.getProperty(OauthSettings.AUTHORIZATION_URL))
            && isHttpUrl(settings.getProperty(OauthSettings.TOKEN_URL))
            && isHttpUrl(settings.getProperty(OauthSettings.USER_INFO_URL))
            && redirectUri() != null
            && !settings.getProperty(OauthSettings.CLIENT_ID).isBlank()
            && !settings.getProperty(OauthSettings.CLIENT_SECRET).isBlank()
            && !settings.getProperty(OauthSettings.USER_ID_FIELD).isBlank();
    }

    URI redirectUri() {
        try {
            URI uri = URI.create(settings.getProperty(OauthSettings.REDIRECT_URL).trim());
            if (!isHttpUrl(uri) || uri.getPath() == null || uri.getPath().isEmpty()) {
                return null;
            }
            return uri;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    String callbackPath() {
        URI redirect = redirectUri();
        return redirect == null ? null : redirect.getPath();
    }

    String newSecret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    String authorizationUrl(String state, String codeVerifier) {
        StringBuilder query = new StringBuilder();
        query.append("response_type=code");
        append(query, "client_id", settings.getProperty(OauthSettings.CLIENT_ID).trim());
        append(query, "redirect_uri", settings.getProperty(OauthSettings.REDIRECT_URL).trim());
        append(query, "scope", settings.getProperty(OauthSettings.SCOPES).trim());
        append(query, "state", state);
        if (settings.getProperty(OauthSettings.USE_PKCE)) {
            append(query, "code_challenge", codeChallenge(codeVerifier));
            append(query, "code_challenge_method", "S256");
        }

        String baseUrl = settings.getProperty(OauthSettings.AUTHORIZATION_URL).trim();
        int fragment = baseUrl.indexOf('#');
        if (fragment >= 0) {
            baseUrl = baseUrl.substring(0, fragment);
        }
        String separator = baseUrl.contains("?") ? "&" : "?";
        return baseUrl + separator + query;
    }

    String fetchSubject(String code, String codeVerifier) throws OauthRequestException {
        String accessToken = requestAccessToken(code, codeVerifier);
        JsonObject userInfo = getJson(
            HttpRequest.newBuilder(URI.create(settings.getProperty(OauthSettings.USER_INFO_URL).trim()))
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .GET()
                .build());
        String subject = readField(userInfo, settings.getProperty(OauthSettings.USER_ID_FIELD).trim());
        if (subject == null || subject.isBlank() || subject.length() > SUBJECT_LENGTH_LIMIT) {
            throw new OauthRequestException("OAuth user info did not contain a usable account id");
        }
        return subject;
    }

    private String requestAccessToken(String code, String codeVerifier) throws OauthRequestException {
        StringBuilder form = new StringBuilder();
        form.append("grant_type=authorization_code");
        append(form, "code", code);
        append(form, "redirect_uri", settings.getProperty(OauthSettings.REDIRECT_URL).trim());
        append(form, "client_id", settings.getProperty(OauthSettings.CLIENT_ID).trim());
        append(form, "client_secret", settings.getProperty(OauthSettings.CLIENT_SECRET).trim());
        if (settings.getProperty(OauthSettings.USE_PKCE)) {
            append(form, "code_verifier", codeVerifier);
        }
        JsonObject token = getJson(
            HttpRequest.newBuilder(URI.create(settings.getProperty(OauthSettings.TOKEN_URL).trim()))
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form.toString()))
                .build());
        JsonElement accessToken = token.get("access_token");
        if (accessToken == null || !accessToken.isJsonPrimitive() || accessToken.getAsString().isBlank()) {
            throw new OauthRequestException("OAuth token response did not contain an access token");
        }
        return accessToken.getAsString();
    }

    private JsonObject getJson(HttpRequest request) throws OauthRequestException {
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new OauthRequestException("OAuth request was interrupted");
        } catch (Exception ex) {
            throw new OauthRequestException("OAuth request failed");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new OauthRequestException("OAuth provider returned status " + response.statusCode());
        }
        try {
            JsonElement parsed = new JsonParser().parse(response.body());
            if (!parsed.isJsonObject()) {
                throw new OauthRequestException("OAuth provider did not return a JSON object");
            }
            return parsed.getAsJsonObject();
        } catch (RuntimeException ex) {
            throw new OauthRequestException("OAuth provider returned invalid JSON");
        }
    }

    private static String readField(JsonObject root, String path) {
        JsonElement current = root;
        for (String part : path.split("\\.")) {
            if (part.isEmpty() || current == null || !current.isJsonObject()) {
                return null;
            }
            current = current.getAsJsonObject().get(part);
        }
        if (current == null || !current.isJsonPrimitive()) {
            return null;
        }
        return current.getAsString();
    }

    private static String codeChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static void append(StringBuilder query, String key, String value) {
        query.append('&').append(urlEncode(key)).append('=').append(urlEncode(value));
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static boolean isHttpUrl(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            return isHttpUrl(URI.create(value.trim()));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean isHttpUrl(URI uri) {
        String scheme = uri.getScheme();
        return "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
    }
}
