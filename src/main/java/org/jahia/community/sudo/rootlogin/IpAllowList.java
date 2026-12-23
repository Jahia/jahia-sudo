package org.jahia.community.sudo.rootlogin;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.config.IssueCode;
import org.jahia.community.sudo.config.SettingsIssues;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A list of IP addresses and CIDR blocks, IPv4 and IPv6. Immutable.
 * <p>
 * It only reads address literals. A host name is never resolved: the text to match can come from a
 * request header, and a lookup would let a client make the server query a name of its choice.
 */
public final class IpAllowList {

    private static final int BITS_PER_BYTE = 8;
    private static final int BYTE_MASK = 0xFF;
    private static final int IPV4_PARTS = 4;
    private static final int MAX_OCTET = 255;
    private static final int MAX_PREFIX_DIGITS = 3;
    private static final byte[] NOT_AN_ADDRESS = new byte[0];
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    /**
     * The characters of an IPv6 literal, at most its longest form. The first character matters:
     * the JDK only reads a text as a literal when it starts with a hexadecimal digit or a colon.
     */
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:][0-9a-fA-F:.]{1,44}");
    private static final IpAllowList EMPTY = new IpAllowList(Collections.emptyList(), Collections.emptyList());

    private final List<Block> blocks;
    private final List<String> entries;

    private IpAllowList(List<Block> blocks, List<String> entries) {
        this.blocks = Collections.unmodifiableList(new ArrayList<>(blocks));
        this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
    }

    /** @return a list that matches no address */
    public static IpAllowList empty() {
        return EMPTY;
    }

    /**
     * Reads a comma-separated list of addresses and CIDR blocks.
     *
     * @param raw      the text, possibly null
     * @param warnings receives one message for each entry that is left out or that is too wide
     * @return the list of the valid entries
     */
    public static IpAllowList parse(String raw, List<String> warnings) {
        SettingsIssues found = new SettingsIssues();
        IpAllowList list = parse(raw, found);
        warnings.addAll(found.messages());
        return list;
    }

    /**
     * Reads a comma-separated list of addresses and CIDR blocks, as {@link #parse(String, List)}
     * does, and names the key and the code of each issue.
     */
    public static IpAllowList parse(String raw, SettingsIssues found) {
        if (raw == null) {
            return EMPTY;
        }
        if (raw.trim().isEmpty()) {
            // A key that is there with an empty value: no address is allowed, as for an entry that cannot be read.
            found.add(RootLoginSettings.KEY_ALLOWED_IPS, IssueCode.INVALID_ADDRESS, "'" + RootLoginSettings.KEY_ALLOWED_IPS
                    + "' is empty: no address is allowed. Leave the key out when no address is allowed");
            return EMPTY;
        }
        List<Block> blocks = new ArrayList<>();
        List<String> entries = new ArrayList<>();
        for (String part : raw.split(",")) {
            String entry = part.trim();
            if (entry.isEmpty()) {
                continue;
            }
            readEntry(entry, found).ifPresent(block -> {
                blocks.add(block);
                entries.add(entry);
            });
        }
        return new IpAllowList(blocks, entries);
    }

    /** Reads one entry, and tells the operator when it is left out or when it is too wide. */
    private static Optional<Block> readEntry(String entry, SettingsIssues found) {
        Optional<Block> block = readBlock(entry);
        if (block.isEmpty()) {
            found.add(RootLoginSettings.KEY_ALLOWED_IPS, IssueCode.INVALID_ADDRESS, "Allowed address '"
                    + SudoAudit.cleanText(entry) + "' ignored: write an IPv4 or IPv6 address, or a CIDR block such as 10.0.0.0/8");
        } else if (block.get().prefixBits == 0) {
            found.add(RootLoginSettings.KEY_ALLOWED_IPS, IssueCode.ADDRESS_TOO_WIDE,
                    "Allowed address '" + SudoAudit.cleanText(entry) + "' matches every address of its family");
        }
        return block;
    }

    public boolean isEmpty() {
        return blocks.isEmpty();
    }

    /** @return the valid entries, as the operator wrote them; cannot be modified */
    public List<String> getEntries() {
        return entries;
    }

    /**
     * @param address an address literal; anything else, null included, matches nothing
     * @return true if the address is in the list
     */
    public boolean matches(String address) {
        if (address == null || blocks.isEmpty()) {
            return false;
        }
        // A link-local IPv6 address can carry the name of its interface, which is not part of it.
        int zone = address.indexOf('%');
        byte[] candidate = toBytes(zone < 0 ? address.trim() : address.substring(0, zone).trim());
        if (candidate.length == 0) {
            return false;
        }
        for (Block block : blocks) {
            if (block.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<Block> readBlock(String entry) {
        int slash = entry.indexOf('/');
        byte[] address = toBytes(slash < 0 ? entry : entry.substring(0, slash));
        if (address.length == 0) {
            return Optional.empty();
        }
        int maxBits = address.length * BITS_PER_BYTE;
        if (slash < 0) {
            return Optional.of(new Block(address, maxBits));
        }
        String prefix = entry.substring(slash + 1);
        if (prefix.isEmpty() || prefix.length() > MAX_PREFIX_DIGITS || !prefix.chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        int bits = Integer.parseInt(prefix);
        return bits > maxBits ? Optional.empty() : Optional.of(new Block(address, bits));
    }

    /**
     * @return the bytes of an address literal (4 for IPv4 and for IPv4 written inside IPv6, else
     *         16), or an empty array if the text is not a literal
     */
    private static byte[] toBytes(String literal) {
        if (IPV4.matcher(literal).matches()) {
            return ipv4(literal);
        }
        if (literal.indexOf(':') < 0 || !IPV6.matcher(literal).matches()) {
            return NOT_AN_ADDRESS;
        }
        try {
            // No lookup can happen here: the text holds a colon and starts as a literal does, so
            // the JDK reads it as an IPv6 literal or rejects it.
            return InetAddress.getByName(literal).getAddress();
        } catch (UnknownHostException e) {
            return NOT_AN_ADDRESS;
        }
    }

    private static byte[] ipv4(String literal) {
        String[] parts = literal.split("\\.");
        byte[] bytes = new byte[IPV4_PARTS];
        for (int i = 0; i < IPV4_PARTS; i++) {
            int octet = Integer.parseInt(parts[i]);
            if (octet > MAX_OCTET) {
                return NOT_AN_ADDRESS;
            }
            bytes[i] = (byte) octet;
        }
        return bytes;
    }

    private static final class Block {

        private final byte[] address;
        private final int prefixBits;

        private Block(byte[] address, int prefixBits) {
            this.address = address;
            this.prefixBits = prefixBits;
        }

        private boolean contains(byte[] candidate) {
            if (candidate.length != address.length) {
                return false;
            }
            int wholeBytes = prefixBits / BITS_PER_BYTE;
            for (int i = 0; i < wholeBytes; i++) {
                if (candidate[i] != address[i]) {
                    return false;
                }
            }
            int remainingBits = prefixBits % BITS_PER_BYTE;
            if (remainingBits == 0) {
                return true;
            }
            int mask = (BYTE_MASK << (BITS_PER_BYTE - remainingBits)) & BYTE_MASK;
            return (candidate[wholeBytes] & mask) == (address[wholeBytes] & mask);
        }
    }
}
