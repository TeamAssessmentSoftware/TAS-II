package sa.core.cot;

/** Affiliation letter of an atom CoT type. */
public enum Affiliation {
    PENDING('p'),
    UNKNOWN('u'),
    ASSUMED_FRIEND('a'),
    FRIEND('f'),
    NEUTRAL('n'),
    SUSPECT('s'),
    HOSTILE('h'),
    JOKER('j'),
    FAKER('k'),
    NONE('o');

    private final char code;

    Affiliation(char code) {
        this.code = code;
    }

    public char code() {
        return code;
    }

    /** Affiliation of an atom type, or empty when the type is not an atom. */
    public static java.util.Optional<Affiliation> of(String cotType) {
        if (cotType == null || cotType.length() < 3 || cotType.charAt(0) != 'a' || cotType.charAt(1) != '-') {
            return java.util.Optional.empty();
        }
        char c = cotType.charAt(2);
        for (Affiliation a : values()) {
            if (a.code == c) {
                return java.util.Optional.of(a);
            }
        }
        return java.util.Optional.empty();
    }

    /** Maps to one of the four MIL-STD-2525 frames. */
    public Affiliation frame() {
        return switch (this) {
            case FRIEND, ASSUMED_FRIEND -> FRIEND;
            case HOSTILE, SUSPECT, JOKER, FAKER -> HOSTILE;
            case NEUTRAL -> NEUTRAL;
            default -> UNKNOWN;
        };
    }
}
