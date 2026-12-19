package org.jahia.community.sudo.admin;

/**
 * A value of the input of a save that cannot be read: a null item, or a list that is too long.
 * The save answers INVALID with the field, after the check of the permission.
 */
public final class InvalidInputException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String field;

    /**
     * @param field   the field of the input, as {@link FieldError} names it
     * @param message what is wrong, without the value
     */
    public InvalidInputException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}
