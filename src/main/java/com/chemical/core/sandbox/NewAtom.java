package com.chemical.core.sandbox;

/** A new atom created by a template, identified by a product label. */
public record NewAtom(String label, Atom atom)
{
    public NewAtom
    {
        if (label == null || label.isBlank())
            throw new SandboxException("new atom label must not be blank");
        if (atom == null) throw new SandboxException("new atom '" + label + "' must not be null");
    }
}
