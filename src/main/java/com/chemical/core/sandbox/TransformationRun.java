package com.chemical.core.sandbox;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Result of applying one {@link ReactionTemplate} to one reactant list.
 *
 * <p>Products are distinct by (role, canonical structure key), sorted
 * deterministically by role then canonical key. Multiple symmetry-equivalent
 * sites may be present in {@link #sites()}; they do not duplicate products.
 * Violations of rejected sites are aggregated in {@link #violations()}.</p>
 */
public record TransformationRun(ReactionTemplate template,
                                List<Reactant> reactants,
                                List<SiteOutcome> sites,
                                List<Product> products,
                                List<Violation> violations)
{
    public TransformationRun
    {
        if (template == null) throw new SandboxException("run template must not be null");
        reactants = reactants == null ? List.of() : List.copyOf(reactants);
        sites = sites == null ? List.of() : List.copyOf(sites);
        products = products == null ? List.of() : List.copyOf(products);
        violations = violations == null ? List.of() : List.copyOf(violations);
    }

    /** True when at least one substrate-slot combination matched. */
    public boolean matched()
    {
        return !sites.isEmpty();
    }

    /** True when at least one site produced valid, conserved products. */
    public boolean applied()
    {
        return sites.stream().anyMatch(SiteOutcome::accepted);
    }

    public boolean hasFailures()
    {
        return !violations.isEmpty();
    }

    public List<Product> products(Product.Role role)
    {
        return products.stream().filter(product -> product.role() == role).collect(Collectors.toUnmodifiableList());
    }

    public List<Product> mainProducts()
    {
        return products(Product.Role.MAIN);
    }

    public List<Product> byproducts()
    {
        return products(Product.Role.BYPRODUCT);
    }

    public List<Product> registeredProducts()
    {
        return products.stream().filter(Product::registered).collect(Collectors.toUnmodifiableList());
    }

    public List<Product> unregisteredProducts()
    {
        return products.stream().filter(product -> !product.registered()).collect(Collectors.toUnmodifiableList());
    }

    public List<Violation.Kind> violationKinds()
    {
        return violations.stream().map(Violation::kind).distinct().collect(Collectors.toUnmodifiableList());
    }

    public Optional<Product> productByKey(String canonicalKey)
    {
        return products.stream().filter(product -> product.canonicalKey().equals(canonicalKey)).findFirst();
    }

    public static Comparator<Product> productOrder()
    {
        return Comparator.comparing((Product product) -> product.role().ordinal())
                .thenComparing(Product::canonicalKey);
    }
}
