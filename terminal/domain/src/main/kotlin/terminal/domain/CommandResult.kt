package terminal.domain

/** The engine's reply to an operator command. */
enum class CommandResult {
    ACCEPTED,

    /** A transaction is already in progress, or its result is still on screen. */
    BUSY,

    /** The command doesn't apply in the current state, such as retry() when no card read failed. */
    NOT_APPLICABLE,
}