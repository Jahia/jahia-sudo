package org.jahia.community.sudo.admin;

/**
 * A value of the form that the module would ignore or replace: the field, a code and a message.
 * The field is a key of the configuration, or {@code rules.<index>.<attribute>} for a rule of the
 * form. Immutable.
 */
public final class FieldError {

    private final String field;
    private final String code;
    private final String message;

    public FieldError(String field, String code, String message) {
        this.field = field;
        this.code = code;
        this.message = message;
    }

    public String getField() {
        return field;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    @Override
    public String toString() {
        return field + " " + code;
    }
}
