package terminal.domain

/** The engine's reply to an operator command. */
enum class CommandResult {
    ACCEPTED,

    /** A transaction is already in progress, or its result is still on screen. */
    BUSY,

    /** The command doesn't apply in the current state, such as retry() when no card read failed. */
    NOT_APPLICABLE,

    /** The amount is zero, negative, or longer than the 12 digits of ISO 8583 field 4. */
    INVALID_AMOUNT,
}
