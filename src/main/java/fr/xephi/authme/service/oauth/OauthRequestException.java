package fr.xephi.authme.service.oauth;

/**
 * Failure while talking to the configured OAuth provider. The message is safe to log.
 */
final class OauthRequestException extends Exception {

    OauthRequestException(String message) {
        super(message);
    }
}
