package com.chemical.core.save;

/**
 * Raised by a {@link SaveMigration} that cannot transform a tag. The message
 * must be safe to log (no payload dumps, bounded length); the registry adds
 * the category and step description to the report.
 */
public class SaveMigrationException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    public SaveMigrationException(String message)
    {
        super(message);
    }

    public SaveMigrationException(String message, Throwable cause)
    {
        super(message, cause);
    }
}
