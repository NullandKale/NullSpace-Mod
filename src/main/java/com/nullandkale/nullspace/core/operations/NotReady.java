package com.nullandkale.nullspace.core.operations;

/**
 * Thrown by work that cannot go on yet because something it needs is still in progress (an area's creatures and items loading), after it has said what with
 * {@link Operations#needs}. An operation's step that throws it fails; a player's request run through {@link Requests#whenReady} runs again once the work is
 * done, instead of telling the player to try again.
 */
public class NotReady extends IllegalArgumentException
{
    public NotReady(String what)
    {
        super(what);
    }
}
