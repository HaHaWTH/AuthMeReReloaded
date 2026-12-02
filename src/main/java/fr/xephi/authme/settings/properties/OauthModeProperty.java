package fr.xephi.authme.settings.properties;

import ch.jalu.configme.properties.BaseProperty;
import ch.jalu.configme.properties.convertresult.ConvertErrorRecorder;
import ch.jalu.configme.resource.PropertyReader;

/**
 * Reads {@code OAuth.enabled} as false, true, or forced.
 * Boolean values stay valid: false disables OAuth and true leaves it optional.
 */
public class OauthModeProperty extends BaseProperty<OauthMode> {

    public OauthModeProperty(String path, OauthMode defaultValue) {
        super(path, defaultValue);
    }

    @Override
    protected OauthMode getFromReader(PropertyReader reader, ConvertErrorRecorder errorRecorder) {
        Object raw = reader.getObject(getPath());
        if (raw == null) {
            return null;
        }
        if (raw instanceof Boolean) {
            return ((Boolean) raw) ? OauthMode.OPTIONAL : OauthMode.DISABLED;
        }
        OauthMode mode = fromText(String.valueOf(raw));
        if (mode == null) {
            errorRecorder.setHasError("OAuth.enabled must be false, true, or forced");
            return getDefaultValue();
        }
        return mode;
    }

    @Override
    public Object toExportValue(OauthMode value) {
        if (value == OauthMode.FORCED) {
            return "forced";
        }
        return value == OauthMode.OPTIONAL;
    }

    private static OauthMode fromText(String raw) {
        String text = raw.trim();
        if ("true".equalsIgnoreCase(text) || "optional".equalsIgnoreCase(text) || "on".equalsIgnoreCase(text)) {
            return OauthMode.OPTIONAL;
        }
        if ("false".equalsIgnoreCase(text) || "disabled".equalsIgnoreCase(text) || "off".equalsIgnoreCase(text)) {
            return OauthMode.DISABLED;
        }
        if ("forced".equalsIgnoreCase(text) || "force".equalsIgnoreCase(text)
            || "required".equalsIgnoreCase(text) || "mandatory".equalsIgnoreCase(text)) {
            return OauthMode.FORCED;
        }
        return null;
    }
}
