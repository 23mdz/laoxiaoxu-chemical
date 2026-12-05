package com.chemical.core.sandbox;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Bond constraint of a substructure pattern: two pattern-atom labels plus the
 * accepted host bond orders. A missing/empty order set means any order 1..3;
 * aromatic rings authored with alternating orders are matched by listing
 * {@code 1,2}.
 */
public record PatternBond(String first, String second, Set<Integer> orders)
{
    public PatternBond
    {
        if (first == null || first.isBlank())
            throw new SandboxException("pattern bond first label must not be blank");
        if (second == null || second.isBlank())
            throw new SandboxException("pattern bond second label must not be blank");
        if (first.equals(second))
            throw new SandboxException("pattern bond endpoints must differ: " + first);
        if (first.compareTo(second) > 0)
        {
            String swap = first;
            first = second;
            second = swap;
        }
        Set<Integer> canonical = new TreeSet<>();
        if (orders != null)
        {
            for (Integer order : orders)
            {
                if (order == null || order < 1 || order > 3)
                    throw new SandboxException("pattern bond order must be 1..3, got " + order);
                canonical.add(order);
            }
        }
        if (canonical.isEmpty()) canonical.addAll(Set.of(1, 2, 3));
        orders = Collections.unmodifiableSet(new LinkedHashSet<>(canonical));
    }

    public static PatternBond of(String first, String second, int... orders)
    {
        if (orders == null || orders.length == 0)
            return new PatternBond(first, second, Set.of(1, 2, 3));
        Set<Integer> set = new TreeSet<>();
        for (int order : orders) set.add(order);
        return new PatternBond(first, second, set);
    }

    public boolean allows(int order)
    {
        return orders.contains(order);
    }

    @Override
    public String toString()
    {
        return first + "-" + second + ":" + orders;
    }
}
