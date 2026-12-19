package org.jahia.community.sudo.config;

/**
 * What is wrong with a value of the configuration. The codes are part of the GraphQL API of the
 * module: the page of the administration shows a message for each of them, next to the field.
 */
public enum IssueCode {
    /** The value must be true or false. */
    INVALID_BOOLEAN,
    /** The number is not a number, or it is outside of its range. */
    OUT_OF_RANGE,
    /** The key of a rule is not rule.&lt;id&gt;.users, .groups, .target or .proofs. */
    INVALID_RULE_KEY,
    /** The identifier of a rule holds characters that are not allowed, or is too long. */
    INVALID_RULE_ID,
    /** Two rules have the same identifier. */
    DUPLICATE_RULE_ID,
    /** A user of a rule holds characters that are not allowed, or the list of users is empty. */
    INVALID_USER,
    /**
     * A group of a rule is not written name or name:siteKey, or holds characters that are not allowed,
     * or the list of groups is empty.
     */
    INVALID_GROUP,
    /** A group of a rule holds every user, and is ignored. */
    EVERYONE_GROUP,
    /** A rule names no valid user and no valid group, and is skipped. */
    NO_PRINCIPAL,
    /** The target of a rule is not a user name, or it is empty. */
    INVALID_TARGET,
    /** A proof of a rule holds characters that are not allowed, or the list of proofs is empty. */
    INVALID_PROOF,
    /** A rule accepts no valid proof, and is skipped. */
    NO_PROOF,
    /** The mode of the root login is neither allow nor deny. */
    INVALID_MODE,
    /** The mode deny is ignored: no rule has root as its target. Advisory: the value is kept. */
    DENY_IGNORED(true),
    /** The name of the header of the address is not the name of a header. */
    INVALID_HEADER,
    /** The header of the address is one that the module cannot read (Forwarded). */
    UNREADABLE_HEADER,
    /** The position in the header is given while no header is named. */
    POSITION_IGNORED,
    /** The position in the header is not first, last or a number in range. */
    INVALID_POSITION,
    /** The trust of the address of the container is ignored because of the named header. */
    TRUST_IGNORED,
    /** The named header is the one that the servlet container reads and rewrites. */
    HEADER_READ_BY_CONTAINER,
    /** An allowed address is not an address nor a CIDR block, or the list of addresses is empty. */
    INVALID_ADDRESS,
    /** An allowed address block matches every address of its family. */
    ADDRESS_TOO_WIDE,
    /**
     * The value holds a placeholder ${...}. Felix FileInstall resolves it when it reads the file, and
     * an unknown variable becomes an empty value: the module refuses the value, and the page too.
     */
    PLACEHOLDER,
    /** The file writes this key with a placeholder ${...}: a save of the page may not replace it. */
    FILE_PLACEHOLDER,
    /** The value is longer than a save of the page accepts. */
    VALUE_TOO_LONG,
    /**
     * The file holds this key with an empty value, which the module refuses, and the save would
     * remove it: the person must give a value, remove the key on purpose, or remove its rule.
     */
    EMPTY_IN_FILE,
    /** The input of the settings API cannot be read: a null item, or a list that is too long. */
    INVALID_INPUT;

    private final boolean advisory;

    IssueCode() {
        this(false);
    }

    IssueCode(boolean advisory) {
        this.advisory = advisory;
    }

    /**
     * @return true if the module still uses the value as it is written and only tells the operator
     *         about a consequence; false if the module ignores or replaces the value
     */
    public boolean isAdvisory() {
        return advisory;
    }
}
