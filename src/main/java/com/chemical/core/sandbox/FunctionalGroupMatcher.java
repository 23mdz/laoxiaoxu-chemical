package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Backtracking subgraph matcher for functional-group/substructure patterns.
 *
 * <p>Hosts are hydrogen-normalized internally ({@link HydrogenNormalizer}), so
 * patterns constrain implicit hydrogens rather than requiring explicit H atoms.
 * Matching verifies atom constraints (element set, charge range, implicit H
 * range, host degree range) and every pattern bond's accepted order; extra host
 * bonds (e.g. ring closures not listed in the pattern) are allowed, i.e. this is
 * subgraph isomorphism, not induced-subgraph isomorphism.</p>
 *
 * <p>Results are deterministic: candidate atoms are scanned in ascending index
 * order and matches are sorted by the host-index vector in pattern declaration
 * order. A bounded LRU cache stores both the per-atom candidate lists and the
 * found matches keyed by (pattern, normalized host graph); stats are exposed for
 * tests and diagnostics. The matcher is mutable (cache + counters) and
 * synchronized, but the returned matches are immutable.</p>
 */
public final class FunctionalGroupMatcher
{
    private static final int DEFAULT_CACHE_CAPACITY = 128;

    private final int cacheCapacity;
    private final LinkedHashMap<CacheKey, Cached> cache;
    private long hits;
    private long misses;
    private long evictions;

    public FunctionalGroupMatcher()
    {
        this(DEFAULT_CACHE_CAPACITY);
    }

    public FunctionalGroupMatcher(int cacheCapacity)
    {
        if (cacheCapacity < 1)
            throw new SandboxException("matcher cache capacity must be >= 1, got " + cacheCapacity);
        this.cacheCapacity = cacheCapacity;
        this.cache = new LinkedHashMap<>(capacityFor(cacheCapacity), 0.75f, true);
    }

    public synchronized List<PatternMatch> match(MolecularGraph host, FunctionalGroupPattern pattern)
    {
        if (host == null) throw new SandboxException("host graph must not be null");
        if (pattern == null) throw new SandboxException("pattern must not be null");
        return entry(host, pattern).matches();
    }

    public synchronized boolean matches(MolecularGraph host, FunctionalGroupPattern pattern)
    {
        return !match(host, pattern).isEmpty();
    }

    public synchronized Map<String, List<PatternMatch>> matchAll(MolecularGraph host,
                                                                 Collection<FunctionalGroupPattern> patterns)
    {
        if (patterns == null) throw new SandboxException("patterns must not be null");
        Map<String, List<PatternMatch>> result = new LinkedHashMap<>();
        for (FunctionalGroupPattern pattern : patterns)
            result.put(pattern.id(), match(host, pattern));
        return Collections.unmodifiableMap(result);
    }

    /**
     * Candidate host atoms (normalized indices) for one pattern atom label.
     * Uses/updates the same cache as {@link #match}.
     */
    public synchronized List<Integer> candidates(MolecularGraph host,
                                                 FunctionalGroupPattern pattern,
                                                 String label)
    {
        if (!pattern.atom(label).isPresent())
            throw new SandboxException("pattern '" + pattern.id() + "' has no atom label '" + label + "'");
        Cached cached = entry(host, pattern);
        for (int i = 0; i < pattern.atoms().size(); i++)
            if (pattern.atoms().get(i).label().equals(label))
                return cached.candidates().get(i);
        throw new SandboxException("pattern '" + pattern.id() + "' has no atom label '" + label + "'");
    }

    public synchronized long cacheHits()
    {
        return hits;
    }

    public synchronized long cacheMisses()
    {
        return misses;
    }

    public synchronized long cacheEvictions()
    {
        return evictions;
    }

    public synchronized int cacheSize()
    {
        return cache.size();
    }

    public synchronized void clearCache()
    {
        cache.clear();
        hits = 0;
        misses = 0;
        evictions = 0;
    }

    private Cached entry(MolecularGraph host, FunctionalGroupPattern pattern)
    {
        MolecularGraph normalized = HydrogenNormalizer.folded(host);
        CacheKey key = new CacheKey(pattern, normalized);
        Cached cached = cache.get(key);
        if (cached != null)
        {
            hits++;
            return cached;
        }
        misses++;
        cached = compute(normalized, pattern);
        cache.put(key, cached);
        while (cache.size() > cacheCapacity)
        {
            var iterator = cache.entrySet().iterator();
            iterator.next();
            iterator.remove();
            evictions++;
        }
        return cached;
    }

    private Cached compute(MolecularGraph host, FunctionalGroupPattern pattern)
    {
        List<PatternAtom> atoms = pattern.atoms();
        List<List<Integer>> candidates = new ArrayList<>(atoms.size());
        int hostAtomCount = host.atomCount();
        for (PatternAtom atom : atoms)
        {
            List<Integer> matching = new ArrayList<>();
            for (int hostIndex = 0; hostIndex < hostAtomCount; hostIndex++)
                if (atom.matches(host.atom(hostIndex), host.degree(hostIndex))) matching.add(hostIndex);
            candidates.add(Collections.unmodifiableList(matching));
        }
        Cached empty = new Cached(Collections.unmodifiableList(candidates), List.of());
        for (List<Integer> candidate : candidates)
            if (candidate.isEmpty()) return empty;
        if (atoms.size() > hostAtomCount) return empty;

        int[] order = matchOrder(pattern, candidates);
        Search search = new Search(host, pattern, candidates, order);
        search.run();
        List<PatternMatch> matches = search.matches;
        matches.sort(new MatchComparator(pattern));
        return new Cached(Collections.unmodifiableList(candidates), Collections.unmodifiableList(matches));
    }

    private static int[] matchOrder(FunctionalGroupPattern pattern, List<List<Integer>> candidates)
    {
        List<PatternAtom> atoms = pattern.atoms();
        Integer[] order = new Integer[atoms.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (first, second) ->
        {
            int compare = Integer.compare(candidates.get(first).size(), candidates.get(second).size());
            if (compare != 0) return compare;
            compare = Integer.compare(pattern.patternDegree(atoms.get(second).label()),
                    pattern.patternDegree(atoms.get(first).label()));
            if (compare != 0) return compare;
            return atoms.get(first).label().compareTo(atoms.get(second).label());
        });
        int[] result = new int[order.length];
        for (int i = 0; i < order.length; i++) result[i] = order[i];
        return result;
    }

    private static int capacityFor(int capacity)
    {
        return Math.max(4, capacity);
    }

    private record CacheKey(FunctionalGroupPattern pattern, MolecularGraph graph)
    {
    }

    private record Cached(List<List<Integer>> candidates, List<PatternMatch> matches)
    {
    }

    private static final class MatchComparator implements Comparator<PatternMatch>
    {
        private final FunctionalGroupPattern pattern;

        private MatchComparator(FunctionalGroupPattern pattern)
        {
            this.pattern = pattern;
        }

        @Override
        public int compare(PatternMatch first, PatternMatch second)
        {
            for (PatternAtom atom : pattern.atoms())
            {
                int compare = Integer.compare(first.atom(atom.label()), second.atom(atom.label()));
                if (compare != 0) return compare;
            }
            return 0;
        }
    }

    private static final class Search
    {
        private final MolecularGraph host;
        private final FunctionalGroupPattern pattern;
        private final List<PatternAtom> atoms;
        private final List<List<Integer>> candidates;
        private final int[] order;
        private final int[] assignment;
        private final boolean[] used;
        private final List<PatternMatch> matches = new ArrayList<>();

        private Search(MolecularGraph host,
                       FunctionalGroupPattern pattern,
                       List<List<Integer>> candidates,
                       int[] order)
        {
            this.host = host;
            this.pattern = pattern;
            this.atoms = pattern.atoms();
            this.candidates = candidates;
            this.order = order;
            this.assignment = new int[atoms.size()];
            Arrays.fill(assignment, -1);
            this.used = new boolean[host.atomCount()];
        }

        private void run()
        {
            search(0);
        }

        private void search(int depth)
        {
            if (depth == order.length)
            {
                LinkedHashMap<String, Integer> mapping = new LinkedHashMap<>();
                for (int i = 0; i < atoms.size(); i++) mapping.put(atoms.get(i).label(), assignment[i]);
                matches.add(new PatternMatch(pattern.id(), pattern.name(), mapping));
                return;
            }
            int patternIndex = order[depth];
            for (int hostIndex : candidates.get(patternIndex))
            {
                if (used[hostIndex]) continue;
                if (!bondsCompatible(patternIndex, hostIndex)) continue;
                assignment[patternIndex] = hostIndex;
                used[hostIndex] = true;
                search(depth + 1);
                used[hostIndex] = false;
                assignment[patternIndex] = -1;
            }
        }

        private boolean bondsCompatible(int patternIndex, int hostIndex)
        {
            PatternAtom atom = atoms.get(patternIndex);
            for (int otherPatternIndex = 0; otherPatternIndex < atoms.size(); otherPatternIndex++)
            {
                int otherHostIndex = assignment[otherPatternIndex];
                if (otherHostIndex < 0) continue;
                Optional<PatternBond> patternBond = pattern.bond(atom.label(), atoms.get(otherPatternIndex).label());
                if (patternBond.isEmpty()) continue;
                Optional<Bond> hostBond = host.bond(hostIndex, otherHostIndex);
                if (hostBond.isEmpty() || !patternBond.get().allows(hostBond.get().order())) return false;
            }
            return true;
        }
    }
}
