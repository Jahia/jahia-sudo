package org.jahia.community.sudo.admin;

/**
 * What a caller asks to save, read only after the check of the permission: input that cannot be
 * read is then refused as invalid, never before the check.
 */
@FunctionalInterface
public interface SaveInput {

    /**
     * @return the save that the caller asks for
     * @throws InvalidInputException when a value of the input cannot be read, such as a null item
     *                               of a list or a list that is too long
     */
    SaveRequest toRequest();
}
