/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.di.impl;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.net.URL;
import java.net.URLConnection;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.maven.api.annotations.Nonnull;
import org.apache.maven.api.di.Provides;
import org.apache.maven.api.di.Qualifier;
import org.apache.maven.api.di.Singleton;
import org.apache.maven.api.di.Typed;
import org.apache.maven.api.logging.LoggerManager;
import org.apache.maven.di.Injector;
import org.apache.maven.di.Key;
import org.apache.maven.di.Scope;

import static org.apache.maven.di.impl.Binding.getPriorityComparator;

public class InjectorImpl implements Injector {

    private final Map<Key<?>, Set<Binding<?>>> bindings = new HashMap<>();
    private final Map<Key<?>, Set<BindingIdentityKey>> bindingKeys = new HashMap<>();
    private final Map<Class<? extends Annotation>, Supplier<Scope>> scopes = new HashMap<>();
    private final Set<String> loadedUrls = new HashSet<>();
    private final ThreadLocal<Set<Key<?>>> resolutionStack = new ThreadLocal<>();

    private volatile Consumer<String> dumpSink =
            s -> LoggerManager.get().getLogger("maven.di.diagnostics").info(s);
    private final InjectorDiagnostics diagnostics = new InjectorDiagnostics(this, bindings, scopes);
    private int registrationDepth;

    public InjectorImpl() {
        bindScope(Singleton.class, new SingletonScope());
    }

    public void setDumpSink(Consumer<String> dumpSink) {
        this.dumpSink = dumpSink != null ? dumpSink : s -> {};
    }

    @Nonnull
    @Override
    public <T> T getInstance(@Nonnull Class<T> key) {
        return getInstance(Key.of(key));
    }

    @Nonnull
    @Override
    public <T> T getInstance(@Nonnull Key<T> key) {
        return getCompiledBinding(new Dependency<>(key, false)).get();
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> void injectInstance(@Nonnull T instance) {
        debugBindings();
        ReflectionUtils.generateInjectingInitializer(Key.of((Class<T>) instance.getClass()))
                .compile(this::getCompiledBinding)
                .accept(instance);
    }

    @Nonnull
    @Override
    public Injector discover(@Nonnull ClassLoader classLoader) {
        registrationDepth++;
        boolean complete = false;
        try {
            Enumeration<URL> enumeration = classLoader.getResources("META-INF/maven/org.apache.maven.api.di.Inject");
            while (enumeration.hasMoreElements()) {
                URL url = enumeration.nextElement();
                if (loadedUrls.add(url.toExternalForm())) {
                    URLConnection connection = url.openConnection();
                    // Uncached, so that closing the stream closes the jar (JDK-8239054)
                    connection.setUseCaches(false);
                    try (InputStream is = connection.getInputStream();
                            BufferedReader reader =
                                    new BufferedReader(new InputStreamReader(Objects.requireNonNull(is)))) {
                        for (String line : reader.lines()
                                .map(String::trim)
                                .filter(l -> !l.isEmpty())
                                .filter(l -> !l.startsWith("#"))
                                .toList()) {
                            Class<?> clazz = classLoader.loadClass(line);
                            bindImplicit(clazz);
                        }
                    }
                }
            }
            complete = true;
        } catch (Exception e) {
            throw new DIException("Error while discovering DI classes from classLoader", e);
        } finally {
            if (--registrationDepth == 0) {
                debugBindings("discovery", !complete);
            }
        }
        return this;
    }

    @Nonnull
    @Override
    public Injector bindScope(@Nonnull Class<? extends Annotation> scopeAnnotation, @Nonnull Scope scope) {
        return bindScope(scopeAnnotation, () -> scope);
    }

    @Nonnull
    @Override
    public Injector bindScope(@Nonnull Class<? extends Annotation> scopeAnnotation, @Nonnull Supplier<Scope> scope) {
        Supplier<Scope> previous = scopes.put(scopeAnnotation, scope);
        diagnostics.registryChanged();
        if (previous != null) {
            debugBindings("registration", true);
            throw new DIException(
                    "Cannot rebind scope annotation class to a different implementation: " + scopeAnnotation);
        }
        return this;
    }

    @Nonnull
    @Override
    public <U> Injector bindInstance(@Nonnull Class<U> clazz, @Nonnull U instance) {
        Key<?> key = Key.of(clazz, ReflectionUtils.qualifierOf(clazz));
        Binding<U> binding = Binding.toInstance(instance).withKey(key);
        return doBind(key, binding);
    }

    @Override
    public <U> Injector bindSupplier(@Nonnull Class<U> clazz, @Nonnull Supplier<U> supplier) {
        return bindSupplier(clazz, supplier, 0);
    }

    @Override
    public <U> Injector bindSupplier(@Nonnull Class<U> clazz, @Nonnull Supplier<U> supplier, int priority) {
        Key<?> key = Key.of(clazz, ReflectionUtils.qualifierOf(clazz));
        Binding<U> binding = Binding.toSupplier(supplier).withKey(key).prioritize(priority);
        return doBind(key, binding);
    }

    @Nonnull
    @Override
    public Injector bindImplicit(@Nonnull Class<?> clazz) {
        registrationDepth++;
        boolean complete = false;
        try {
            Key<?> key = Key.of(clazz, ReflectionUtils.qualifierOf(clazz));
            if (clazz.isInterface()) {
                bindEmptyKey(key);
                if (key.getQualifier() != null) {
                    bindEmptyKey(Key.ofType(clazz));
                }
            } else if (!Modifier.isAbstract(clazz.getModifiers())) {
                Binding<?> binding = ReflectionUtils.generateImplicitBinding(key);
                doBind(key, binding);
            }
            complete = true;
            return this;
        } finally {
            if (--registrationDepth == 0 && !complete) {
                debugBindings("registration", true);
            }
        }
    }

    private void bindEmptyKey(Key<?> key) {
        if (!bindings.containsKey(key)) {
            bindings.put(key, new HashSet<>());
            diagnostics.registryChanged();
        }
    }

    private final LinkedHashSet<Key<?>> current = new LinkedHashSet<>();

    private Injector doBind(Key<?> key, Binding<?> binding) {
        registrationDepth++;
        boolean complete = false;
        try {
            if (!current.add(key)) {
                current.add(key);
                throw new DIException("Circular references: " + current);
            }
            try {
                doBindImplicit(key, binding);
                Class<?> cls = key.getRawType().getSuperclass();
                while (cls != Object.class && cls != null) {
                    doBindImplicit(Key.of(cls, key.getQualifier()), binding);
                    if (key.getQualifier() != null) {
                        bind(Key.ofType(cls), binding);
                    }
                    cls = cls.getSuperclass();
                }
                complete = true;
                return this;
            } finally {
                current.remove(key);
            }
        } finally {
            if (--registrationDepth == 0 && !complete) {
                debugBindings("registration", true);
            }
        }
    }

    protected <U> Injector bind(Key<U> key, Binding<U> b) {
        Set<BindingIdentityKey> seen = bindingKeys.computeIfAbsent(key, $ -> new HashSet<>());
        if (seen.add(new BindingIdentityKey(b))) {
            bindings.computeIfAbsent(key, $ -> new HashSet<>()).add(b);
            diagnostics.registryChanged();
        }
        return this;
    }

    private enum BindingIdentityKind {
        EXPLICIT,
        INSTANCE,
        SUPPLIER,
        BINDING
    }

    /**
     * Hashable equivalence key for deduplicating registered bindings in O(1) amortized time.
     * Mirrors the previous {@code isSameBinding} contract: explicit registration identities use
     * {@link Objects#equals(Object, Object)}, while {@code BindingToInstance},
     * {@code BindingToSupplier}, and other bindings use reference identity.
     */
    private static final class BindingIdentityKey {
        private final Key<?> originalKey;
        private final int priority;
        private final Annotation scope;
        private final BindingIdentityKind kind;
        private final Object identity;
        private final int hashCode;

        private BindingIdentityKey(Binding<?> binding) {
            this.originalKey = binding.getOriginalKey();
            this.priority = binding.getPriority();
            this.scope = binding.getScope();
            Object explicitIdentity = binding.getRegistrationIdentity();
            if (explicitIdentity != binding) {
                this.kind = BindingIdentityKind.EXPLICIT;
                this.identity = explicitIdentity;
            } else if (binding instanceof Binding.BindingToInstance<?> instanceBinding) {
                this.kind = BindingIdentityKind.INSTANCE;
                this.identity = instanceBinding.instance;
            } else if (binding instanceof Binding.BindingToSupplier<?> supplierBinding) {
                this.kind = BindingIdentityKind.SUPPLIER;
                this.identity = supplierBinding.supplier;
            } else {
                this.kind = BindingIdentityKind.BINDING;
                this.identity = binding;
            }
            int identityHash = kind == BindingIdentityKind.EXPLICIT
                    ? Objects.hashCode(identity)
                    : System.identityHashCode(identity);
            this.hashCode = Objects.hash(originalKey, priority, scope, kind, identityHash);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof BindingIdentityKey other)) {
                return false;
            }
            if (hashCode != other.hashCode
                    || priority != other.priority
                    || kind != other.kind
                    || !Objects.equals(originalKey, other.originalKey)
                    || !Objects.equals(scope, other.scope)) {
                return false;
            }
            return kind == BindingIdentityKind.EXPLICIT
                    ? Objects.equals(identity, other.identity)
                    : identity == other.identity;
        }

        @Override
        public int hashCode() {
            return hashCode;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    protected <T> Set<Binding<T>> getBindings(Key<T> key) {
        return (Set) bindings.get(key);
    }

    protected Set<Key<?>> getBoundKeys() {
        return bindings.keySet();
    }

    public Map<Key<?>, Set<Binding<?>>> getBindings() {
        return bindings;
    }

    public <T> Set<Binding<T>> getAllBindings(Class<T> clazz) {
        return getBindings(Key.of(clazz));
    }

    public <Q> Supplier<Q> getCompiledBinding(Dependency<Q> dep) {
        debugBindings();
        Key<Q> key = dep.key();
        Supplier<Q> originalSupplier = doGetCompiledBinding(dep);
        return () -> {
            checkCyclicDependency(key);
            try {
                return originalSupplier.get();
            } finally {
                removeFromResolutionStack(key);
            }
        };
    }

    /**
     * Resolves a compiled binding supplier for the given dependency.
     *
     * <p>The resolution rules differ by key type:
     * <ul>
     *   <li><b>Scalar types</b>: a single binding must exist; ambiguous bindings throw
     *       {@link DIException}. If no binding exists and the dependency is optional,
     *       returns a supplier of {@code null}; otherwise throws {@link DIException}.</li>
     *   <li><b>{@code List<T>}</b>: returns all bindings for {@code T}, sorted by priority.
     *       If no bindings are registered for {@code T}, returns an empty list —
     *       this is not an error condition.</li>
     *   <li><b>{@code Map<String, T>}</b>: returns all named bindings for {@code T} keyed
     *       by their qualifier. If no bindings are registered for {@code T}, returns an
     *       empty map — this is not an error condition.</li>
     * </ul>
     *
     * @param dep the dependency to resolve
     * @return a supplier that produces the bound instance(s)
     * @throws DIException if a required scalar binding is absent or ambiguous
     */
    public <Q> Supplier<Q> doGetCompiledBinding(Dependency<Q> dep) {
        Key<Q> key = dep.key();
        Set<Binding<Q>> res = getBindings(key);
        if (res != null && !res.isEmpty()) {
            List<Binding<Q>> bindingList = new ArrayList<>(res);
            Comparator<Binding<?>> comparator = key.getQualifier() == null
                    ? getPriorityComparator().thenComparing(b -> !isDefaultBinding(b))
                    : getPriorityComparator();
            bindingList.sort(comparator);
            Binding<Q> binding = bindingList.get(0);
            if (bindingList.size() > 1 && comparator.compare(binding, bindingList.get(1)) == 0) {
                throw new DIException("Ambiguous bindings for key " + key.getDisplayString() + ":\n"
                        + bindingList.stream()
                                .filter(b -> comparator.compare(binding, b) == 0)
                                .map(b -> b + " (priority=" + b.getPriority() + ")")
                                .sorted()
                                .collect(Collectors.joining("\n - ", " - ", ""))
                        + "\nUse a qualifier or a distinct @Priority to select a single binding.");
            }
            return compile(binding);
        }
        if (key.getRawType() == List.class) {
            Set<Binding<Object>> res2 = getBindings(key.getTypeParameter(0));
            if (res2 != null) {
                // Sort bindings by priority (highest first) for deterministic ordering
                List<Binding<Object>> sortedBindings = new ArrayList<>(res2);
                sortedBindings.sort(getPriorityComparator());

                List<Supplier<Object>> list =
                        sortedBindings.stream().map(this::compile).collect(Collectors.toList());
                //noinspection unchecked
                return () -> (Q) list(list, Supplier::get);
            }
            // No bindings registered for this type — an empty list is the correct result,
            // not an error. Callers such as Lookup.lookupList() document "may be empty if
            // no components found" and must not receive a DIException for absent bindings.
            //noinspection unchecked
            return () -> (Q) List.of();
        }
        if (key.getRawType() == Map.class) {
            Key<?> k = key.getTypeParameter(0);
            Key<Object> v = key.getTypeParameter(1);
            Set<Binding<Object>> res2 = getBindings(v);
            if (k.getRawType() == String.class && res2 != null) {
                Map<String, Binding<Object>> namedBindings = res2.stream()
                        .filter(b -> b.getOriginalKey() == null
                                || b.getOriginalKey().getQualifier() == null
                                || b.getOriginalKey().getQualifier() instanceof String)
                        .collect(Collectors.toMap(InjectorImpl::bindingName, b -> b, (first, second) -> {
                            throw duplicateBindings(v, first, second);
                        }));
                Map<String, Supplier<Object>> map = namedBindings.entrySet().stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, e -> compile(e.getValue())));
                //noinspection unchecked
                return () -> (Q) map(map, Supplier::get);
            }
            // No bindings registered for this type — an empty map is the correct result.
            if (k.getRawType() == String.class) {
                //noinspection unchecked
                return () -> (Q) Map.of();
            }
        }
        if (dep.optional()) {
            return () -> null;
        }
        throw new DIException("No binding to construct an instance for key "
                + key.getDisplayString() + ".  Existing bindings:\n"
                + getBoundKeys().stream()
                        .map(Key::toString)
                        .map(String::trim)
                        .sorted()
                        .distinct()
                        .collect(Collectors.joining("\n - ", " - ", "")));
    }

    private static boolean isDefaultBinding(Binding<?> binding) {
        Key<?> key = binding.getOriginalKey();
        Object qualifier = key != null ? key.getQualifier() : null;
        return qualifier == null || "".equals(qualifier);
    }

    private static String bindingName(Binding<?> binding) {
        return binding.getOriginalKey() != null
                ? (String) binding.getOriginalKey().getQualifier()
                : null;
    }

    private static DIException duplicateBindings(Key<?> valueKey, Binding<?> first, Binding<?> second) {
        Object qualifier =
                first.getOriginalKey() != null ? first.getOriginalKey().getQualifier() : null;
        Key<?> duplicateKey = qualifier != null ? Key.ofType(valueKey.getType(), qualifier) : valueKey;
        return new DIException("Duplicate bindings for key " + duplicateKey.getDisplayString() + ":\n"
                + " - " + first
                + "\n - " + second
                + "\nRemove one of the conflicting bindings or use distinct @Named qualifiers.");
    }

    @SuppressWarnings("unchecked")
    protected <Q> Supplier<Q> compile(Binding<Q> binding) {
        Supplier<Q> compiled = binding.compile(this::getCompiledBinding);
        if (binding.getScope() != null) {
            Scope scope = scopes.entrySet().stream()
                    .filter(e -> e.getKey().isInstance(binding.getScope()))
                    .findFirst()
                    .map(Map.Entry::getValue)
                    .orElseThrow(() -> new DIException("Scope not bound for annotation "
                            + binding.getScope().annotationType()))
                    .get();
            compiled = scope.scope((Key<Q>) binding.getOriginalKey(), compiled);
        }
        return compiled;
    }

    protected void doBindImplicit(Key<?> key, Binding<?> binding) {
        if (binding != null) {
            // For non-explicit bindings, also bind all their base classes and interfaces according to the @Type
            Object qualifier = key.getQualifier();
            Class<?> type = key.getRawType();
            Set<Class<?>> types = getBoundTypes(type.getAnnotation(Typed.class), type);
            for (Type t : Types.getAllSuperTypes(type)) {
                if (types == null || types.contains(Types.getRawType(t))) {
                    bind(Key.ofType(t, qualifier), binding);
                    if (qualifier != null) {
                        bind(Key.ofType(t), binding);
                    }
                }
            }
        }
        // Bind inner classes
        for (Class<?> inner : key.getRawType().getDeclaredClasses()) {
            boolean hasQualifier = Stream.of(inner.getAnnotations())
                    .anyMatch(ann -> ann.annotationType().isAnnotationPresent(Qualifier.class));
            if (hasQualifier) {
                bindImplicit(inner);
            }
        }
        // Bind inner providers
        for (Method method : key.getRawType().getDeclaredMethods()) {
            if (method.isAnnotationPresent(Provides.class)) {
                if (method.getTypeParameters().length != 0) {
                    throw new DIException("Parameterized method are not supported " + method);
                }
                Object qualifier = ReflectionUtils.qualifierOf(method);
                Annotation scope = ReflectionUtils.scopeOf(method);
                Type returnType = method.getGenericReturnType();
                Set<Class<?>> types = getBoundTypes(method.getAnnotation(Typed.class), Types.getRawType(returnType));
                Binding<Object> bind = ReflectionUtils.bindingFromMethod(method).scope(scope);
                for (Type t : Types.getAllSuperTypes(returnType)) {
                    if (types == null || types.contains(Types.getRawType(t))) {
                        bind(Key.ofType(t, qualifier), bind);
                        if (qualifier != null) {
                            bind(Key.ofType(t), bind);
                        }
                    }
                }
            }
        }
    }

    private static Set<Class<?>> getBoundTypes(Typed typed, Class<?> clazz) {
        if (typed != null) {
            Class<?>[] typesArray = typed.value();
            if (typesArray == null || typesArray.length == 0) {
                Set<Class<?>> types = new HashSet<>(Arrays.asList(clazz.getInterfaces()));
                types.add(Object.class);
                return types;
            } else {
                return new HashSet<>(Arrays.asList(typesArray));
            }
        } else {
            return null;
        }
    }

    protected <K, V, T> Map<K, V> map(Map<K, T> map, Function<T, V> mapper) {
        return new WrappingMap<>(map, mapper);
    }

    private static class WrappingMap<K, V, T> extends AbstractMap<K, V> {

        private final Map<K, T> delegate;
        private final Function<T, V> mapper;

        WrappingMap(Map<K, T> delegate, Function<T, V> mapper) {
            this.delegate = delegate;
            this.mapper = mapper;
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<K, V>> iterator() {
                    Iterator<Entry<K, T>> it = delegate.entrySet().iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return it.hasNext();
                        }

                        @Override
                        public Entry<K, V> next() {
                            Entry<K, T> n = it.next();
                            return new SimpleImmutableEntry<>(n.getKey(), mapper.apply(n.getValue()));
                        }
                    };
                }

                @Override
                public int size() {
                    return delegate.size();
                }
            };
        }
    }

    protected <Q, T> List<Q> list(List<T> bindingList, Function<T, Q> mapper) {
        return new WrappingList<>(bindingList, mapper);
    }

    private static class WrappingList<Q, T> extends AbstractList<Q> {

        private final List<T> delegate;
        private final Function<T, Q> mapper;

        WrappingList(List<T> delegate, Function<T, Q> mapper) {
            this.delegate = delegate;
            this.mapper = mapper;
        }

        @Override
        public Q get(int index) {
            return mapper.apply(delegate.get(index));
        }

        @Override
        public int size() {
            return delegate.size();
        }
    }

    private void checkCyclicDependency(Key<?> key) {
        Set<Key<?>> stack = resolutionStack.get();
        if (stack == null) {
            stack = new LinkedHashSet<>();
            resolutionStack.set(stack);
        }
        if (!stack.add(key)) {
            throw new DIException("Cyclic dependency detected: "
                    + stack.stream().map(Key::getDisplayString).collect(Collectors.joining(" -> "))
                    + " -> "
                    + key.getDisplayString());
        }
    }

    private void removeFromResolutionStack(Key<?> key) {
        Set<Key<?>> stack = resolutionStack.get();
        if (stack != null) {
            stack.remove(key);
            if (stack.isEmpty()) {
                resolutionStack.remove();
            }
        }
    }

    private static class SingletonScope implements Scope {
        Map<Key<?>, Supplier<?>> cache = new ConcurrentHashMap<>();

        @Nonnull
        @SuppressWarnings("unchecked")
        @Override
        public <T> Supplier<T> scope(@Nonnull Key<T> key, @Nonnull Supplier<T> unscoped) {
            return (Supplier<T>) cache.computeIfAbsent(key, k -> new Supplier<T>() {
                volatile T instance;

                @Override
                public T get() {
                    if (instance == null) {
                        synchronized (this) {
                            if (instance == null) {
                                instance = unscoped.get();
                            }
                        }
                    }
                    return instance;
                }
            });
        }
    }

    /**
     * Captures a human-readable snapshot of the current native registry for Maven internals,
     * including direct binding map and metadata changes, without resolving components.
     * Registration must not run concurrently with this method.
     */
    public String dumpBindings() {
        return diagnostics.dumpBindings();
    }

    /** Diagnostic checkpoint for native and bridge resolution entry points. */
    protected final void debugBindings() {
        debugBindings("lookup", false);
    }

    private void debugBindings(String reason, boolean partial) {
        diagnostics.checkpoint(reason, partial);
    }

    /** Supplies diagnostic styling without resolving components from this injector. */
    protected BindingStyler getBindingStyler() {
        return BindingStyler.NONE;
    }

    /** Writes a complete diagnostic block via the configured dump sink. */
    protected void writeDump(String dump) {
        dumpSink.accept(dump);
    }

    /**
     * Release all internal state so this Injector can be GC’d
     * (and so that subsequent tests start from a clean slate).
     * @since 4.2.0
     */
    public void dispose() {
        // First, clear any singleton‐scope caches
        scopes.values().stream()
                .map(Supplier::get)
                .filter(scope -> scope instanceof SingletonScope)
                .map(scope -> (SingletonScope) scope)
                .forEach(singleton -> singleton.cache.clear());

        // Now clear everything else
        bindings.clear();
        bindingKeys.clear();
        scopes.clear();
        loadedUrls.clear();
        resolutionStack.remove();
        diagnostics.reset();
        diagnostics.registryChanged();
    }
}
