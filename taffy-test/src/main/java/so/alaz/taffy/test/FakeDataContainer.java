package so.alaz.taffy.test;

import net.kyori.adventure.key.Key;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.ListPersistentDataType;
import org.bukkit.persistence.PersistentDataAdapterContext;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A {@link PersistentDataContainer} held in memory, which reads and writes values as Paper's does, so a test of data
 * kept on an item, an entity or a chunk needs no server.
 *
 * <p>A value is stored as its primitive form, {@link PersistentDataType#toPrimitive}, beside the primitive type it
 * was stored as, and read back through {@link PersistentDataType#fromPrimitive}, both with this container's
 * {@link #getAdapterContext()}. A type is matched by its primitive type, as on a server:
 * <ul>
 *   <li>A value set as {@link PersistentDataType#BOOLEAN} reads as {@link PersistentDataType#BYTE} too, and a value
 *       set as {@link PersistentDataType#TAG_CONTAINER_ARRAY} reads as {@code PersistentDataType.LIST.dataContainers()}
 *       and back, since a server stores both as one list of containers.</li>
 *   <li>{@link #has(NamespacedKey, PersistentDataType)} of a list type compares the element type of the stored list
 *       at its first depth only, as Paper's does. {@link #get} compares it at every depth.</li>
 *   <li>An empty list matches every list type, as an empty list on a server does.</li>
 *   <li>{@link #get} and {@link #getOrDefault} of a key that holds a value of another primitive type throw
 *       {@link IllegalArgumentException}, as a server does.</li>
 * </ul>
 *
 * <p>An array, a list and a nested container are copied when they are stored and when they are read, so a change to
 * what was passed in or read out does not reach the container. A list read out is the view the list type's
 * {@code fromPrimitive} makes of a copy, as on a server: its elements can be removed, but not added or replaced.
 * A nested container
 * must be one this class made, such as one from {@link PersistentDataAdapterContext#newPersistentDataContainer()} of
 * {@link #getAdapterContext()}: another one is refused with {@link IllegalArgumentException}, as a server refuses a
 * container it did not make. A null key, type, value or container is refused with {@link IllegalArgumentException},
 * as Paper's contract says.
 *
 * <p>{@link #serializeToBytes()} and {@link #readFromBytes(byte[], boolean)} throw
 * {@link UnsupportedOperationException}, since the byte form is the server's NBT. {@link #copyTo} copies into
 * another container of this class, and into any other container for every value but a list or a nested container,
 * for which it throws {@link UnsupportedOperationException}.
 *
 * <p>Two containers of this class are equal when they hold the same keys with equal values of the same primitive
 * types, arrays compared by their elements and two empty lists equal whatever type they were set with. The keys are
 * kept in the order they were first set. A container is not thread-safe.
 *
 * @since 0.4.31
 */
public final class FakeDataContainer implements PersistentDataContainer {

    private static final List<PersistentDataType<?, ?>> PRIMITIVES = List.of(
        PersistentDataType.BYTE, PersistentDataType.SHORT, PersistentDataType.INTEGER, PersistentDataType.LONG,
        PersistentDataType.FLOAT, PersistentDataType.DOUBLE, PersistentDataType.STRING, PersistentDataType.BYTE_ARRAY,
        PersistentDataType.INTEGER_ARRAY, PersistentDataType.LONG_ARRAY, PersistentDataType.TAG_CONTAINER);

    private static final PersistentDataAdapterContext CONTEXT = FakeDataContainer::new;

    /** The type key of an empty list, which matches every list type. */
    private static final Object EMPTY_LIST = new Object();

    /**
     * A value in its stored form and the primitive type it was stored as. An array of containers is stored as a list
     * of them.
     */
    private record Stored(PersistentDataType<?, ?> type, Object value) {
    }

    private final Map<NamespacedKey, Stored> values = new LinkedHashMap<>();

    /** An empty container. */
    public FakeDataContainer() {
    }

    /**
     * Stores the value under the key, in the primitive form the type gives it, in place of any value the key held.
     *
     * @throws IllegalArgumentException if the key, the type or the value is null, the primitive type of the type is
     *     not one a container stores, or the value holds a container this class did not make
     */
    @Override
    public <P, C> void set(NamespacedKey key, PersistentDataType<P, C> type, C value) {
        notNull(key, "key");
        notNull(type, "type");
        notNull(value, "value");
        PersistentDataType<?, ?> storage = storage(type);
        P primitive = type.toPrimitive(value, CONTEXT);
        notNull(primitive, "the primitive form of the value");
        values.put(key, new Stored(storage, store(primitive)));
    }

    /** @throws IllegalArgumentException if the key is null */
    @Override
    public void remove(NamespacedKey key) {
        values.remove(notNull(key, "key"));
    }

    /**
     * Whether the key holds a value that reads as the type.
     *
     * @throws IllegalArgumentException if the key or the type is null, or the key holds a value and the primitive
     *     type of the type is not one a container stores
     */
    @Override
    public <P, C> boolean has(NamespacedKey key, PersistentDataType<P, C> type) {
        notNull(type, "type");
        Stored stored = values.get(notNull(key, "key"));
        return stored != null && matches(stored.type(), stored.value(), storage(type), false);
    }

    /** @throws IllegalArgumentException if the key is null */
    @Override
    public boolean has(NamespacedKey key) {
        return values.containsKey(notNull(key, "key"));
    }

    /**
     * The value under the key, read back through the type.
     *
     * @return the value, or null when the key holds none
     * @throws IllegalArgumentException if the key or the type is null, the key holds a value of another primitive
     *     type, or the key holds a value and the primitive type of the type is not one a container stores
     */
    @Override
    public <P, C> @Nullable C get(NamespacedKey key, PersistentDataType<P, C> type) {
        notNull(type, "type");
        Stored stored = values.get(notNull(key, "key"));
        if (stored == null) {
            return null;
        }
        PersistentDataType<?, ?> asked = storage(type);
        if (!matches(stored.type(), stored.value(), asked, true)) {
            throw new IllegalArgumentException("the value under " + key + " is stored as "
                + name(stored.type()) + ", not as " + name(asked));
        }
        return type.fromPrimitive(type.getPrimitiveType().cast(read(stored.value(), type)), CONTEXT);
    }

    /**
     * The value under the key as {@link #get} reads it, or the default when the key holds none.
     *
     * @throws IllegalArgumentException as {@link #get} does
     */
    @Override
    public <P, C> C getOrDefault(NamespacedKey key, PersistentDataType<P, C> type, C defaultValue) {
        C value = get(key, type);
        return value == null ? defaultValue : value;
    }

    /**
     * The primitive type the value under the key is stored as, or null when the key holds none. An array of
     * containers is stored as {@code PersistentDataType.LIST.dataContainers()}, and a list as a list of the primitive
     * type of its elements.
     *
     * @throws IllegalArgumentException if the key is null
     */
    // No @Override: the oldest supported paper-api has no such method.
    public @Nullable PersistentDataType<?, ?> getPrimitiveStorageType(Key key) {
        notNull(key, "key");
        Stored stored = values.get(new NamespacedKey(key.namespace(), key.value()));
        return stored == null ? null : stored.type();
    }

    /** The keys, in the order they were first set, as a set that cannot be changed. */
    @Override
    public Set<NamespacedKey> getKeys() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(values.keySet()));
    }

    @Override
    public boolean isEmpty() {
        return values.isEmpty();
    }

    @Override
    public int getSize() {
        return values.size();
    }

    /**
     * Copies each value into the other container, in place of a value the other holds under that key only when
     * {@code replace} is true.
     *
     * @throws IllegalArgumentException if the other container is null
     * @throws UnsupportedOperationException if the other container is not one of this class and a value is a list or
     *     a nested container; the values before it are copied
     */
    @Override
    public void copyTo(PersistentDataContainer other, boolean replace) {
        notNull(other, "other");
        for (Map.Entry<NamespacedKey, Stored> entry : values.entrySet()) {
            if (!replace && other.has(entry.getKey())) {
                continue;
            }
            Stored stored = entry.getValue();
            if (other instanceof FakeDataContainer fake) {
                fake.values.put(entry.getKey(), new Stored(stored.type(), store(stored.value())));
            } else {
                copyPrimitive(other, entry.getKey(), stored);
            }
        }
    }

    /**
     * A context whose {@link PersistentDataAdapterContext#newPersistentDataContainer()} gives a new empty container
     * of this class.
     */
    @Override
    public PersistentDataAdapterContext getAdapterContext() {
        return CONTEXT;
    }

    /** Throws {@link UnsupportedOperationException}: the byte form is the server's NBT. */
    @Override
    public byte[] serializeToBytes() {
        throw new UnsupportedOperationException("a FakeDataContainer has no byte form");
    }

    /** Throws {@link UnsupportedOperationException}: the byte form is the server's NBT. */
    @Override
    public void readFromBytes(byte[] bytes, boolean clear) {
        throw new UnsupportedOperationException("a FakeDataContainer has no byte form");
    }

    /** A copy of this container, with copies of its values. */
    public FakeDataContainer copy() {
        FakeDataContainer copy = new FakeDataContainer();
        copyTo(copy, true);
        return copy;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof FakeDataContainer that) || !values.keySet().equals(that.values.keySet())) {
            return false;
        }
        for (Map.Entry<NamespacedKey, Stored> entry : values.entrySet()) {
            Stored mine = entry.getValue();
            Stored theirs = that.values.get(entry.getKey());
            if (!typeKey(mine.type(), mine.value()).equals(typeKey(theirs.type(), theirs.value()))
                || !equal(mine.value(), theirs.value())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        return values.keySet().hashCode();
    }

    @Override
    public String toString() {
        StringBuilder out = new StringBuilder("FakeDataContainer{");
        String separator = "";
        for (Map.Entry<NamespacedKey, Stored> entry : values.entrySet()) {
            out.append(separator).append(entry.getKey()).append('=').append(text(entry.getValue().value()));
            separator = ", ";
        }
        return out.append('}').toString();
    }

    private static <T> T notNull(@Nullable T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return value;
    }

    /** The primitive type a value of {@code type} is stored as: a list of its elements' storage, or a primitive. */
    private static PersistentDataType<?, ?> storage(PersistentDataType<?, ?> type) {
        if (type instanceof ListPersistentDataType<?, ?> list) {
            return PersistentDataType.LIST.listTypeFrom(storage(list.elementType()));
        }
        if (type.getPrimitiveType() == PersistentDataContainer[].class) {
            return PersistentDataType.LIST.dataContainers();
        }
        for (PersistentDataType<?, ?> primitive : PRIMITIVES) {
            if (primitive.getPrimitiveType() == type.getPrimitiveType()) {
                return primitive;
            }
        }
        throw new IllegalArgumentException(type.getPrimitiveType().getName() + " is not a primitive type a"
            + " container stores");
    }

    /**
     * Whether a value stored as {@code stored} reads as {@code asked}. An empty list matches every list type. With
     * {@code deep} false, the element types of a list are compared at the first depth only.
     */
    private static boolean matches(PersistentDataType<?, ?> stored, Object value, PersistentDataType<?, ?> asked,
                                   boolean deep) {
        if (!(asked instanceof ListPersistentDataType<?, ?> askedList)) {
            return !(stored instanceof ListPersistentDataType<?, ?>) && stored == asked;
        }
        if (!(stored instanceof ListPersistentDataType<?, ?> storedList)) {
            return false;
        }
        List<?> elements = (List<?>) value;
        if (elements.isEmpty()) {
            return true;
        }
        PersistentDataType<?, ?> storedElement = storedList.elementType();
        PersistentDataType<?, ?> askedElement = askedList.elementType();
        if (!deep) {
            boolean storedIsList = storedElement instanceof ListPersistentDataType<?, ?>;
            boolean askedIsList = askedElement instanceof ListPersistentDataType<?, ?>;
            return storedIsList ? askedIsList : !askedIsList && storedElement == askedElement;
        }
        for (Object element : elements) {
            if (!matches(storedElement, element, askedElement, true)) {
                return false;
            }
        }
        return true;
    }

    /** What decides whether two stored values have the same type: an empty list has the same type as any other. */
    private static Object typeKey(PersistentDataType<?, ?> type, Object value) {
        if (!(type instanceof ListPersistentDataType<?, ?> list)) {
            return type;
        }
        List<?> elements = (List<?>) value;
        if (elements.isEmpty()) {
            return EMPTY_LIST;
        }
        List<Object> keys = new ArrayList<>(elements.size());
        for (Object element : elements) {
            keys.add(typeKey(list.elementType(), element));
        }
        return keys;
    }

    private static String name(PersistentDataType<?, ?> type) {
        if (type instanceof ListPersistentDataType<?, ?> list) {
            return "a list of " + name(list.elementType());
        }
        return type.getPrimitiveType().getSimpleName();
    }

    @SuppressWarnings("unchecked")
    private static void copyPrimitive(PersistentDataContainer other, NamespacedKey key, Stored stored) {
        if (stored.type() instanceof ListPersistentDataType<?, ?>
            || stored.value() instanceof PersistentDataContainer) {
            throw new UnsupportedOperationException("the value under " + key + " is stored as "
                + name(stored.type()) + " and is copied only into a FakeDataContainer");
        }
        PersistentDataType<Object, Object> type = (PersistentDataType<Object, Object>) stored.type();
        other.set(key, type, read(stored.value()));
    }

    /**
     * The stored form of a primitive value: a copy, with an array of containers as a list, and lists that cannot be
     * changed. Strings and boxed numbers are immutable and kept as they are.
     */
    private static Object store(Object value) {
        return switch (value) {
            case byte[] bytes -> bytes.clone();
            case int[] ints -> ints.clone();
            case long[] longs -> longs.clone();
            case PersistentDataContainer[] containers -> store(Arrays.asList(containers));
            case PersistentDataContainer container -> {
                if (!(container instanceof FakeDataContainer fake)) {
                    throw new IllegalArgumentException("a nested container must be a FakeDataContainer, such as"
                        + " one from getAdapterContext().newPersistentDataContainer()");
                }
                yield fake.copy();
            }
            case List<?> list -> {
                List<Object> copies = new ArrayList<>(list.size());
                for (Object element : list) {
                    copies.add(store(notNull(element, "a list element")));
                }
                yield List.copyOf(copies);
            }
            default -> value;
        };
    }

    /**
     * A copy of a stored value in the primitive form of {@code type}: a stored list is an array of containers where
     * the type's primitive type, or that of an element type, is one.
     */
    private static Object read(Object value, PersistentDataType<?, ?> type) {
        if (type.getPrimitiveType() == PersistentDataContainer[].class) {
            return ((List<?>) read(value)).toArray(PersistentDataContainer[]::new);
        }
        if (type instanceof ListPersistentDataType<?, ?> list) {
            List<Object> copies = new ArrayList<>();
            for (Object element : (List<?>) value) {
                copies.add(read(element, list.elementType()));
            }
            return copies;
        }
        return read(value);
    }

    /** A copy of a stored value to hand out. */
    private static Object read(Object value) {
        return switch (value) {
            case byte[] bytes -> bytes.clone();
            case int[] ints -> ints.clone();
            case long[] longs -> longs.clone();
            case FakeDataContainer container -> container.copy();
            case List<?> list -> {
                List<Object> copies = new ArrayList<>(list.size());
                for (Object element : list) {
                    copies.add(read(element));
                }
                yield copies;
            }
            default -> value;
        };
    }

    private static boolean equal(Object one, Object other) {
        return switch (one) {
            case byte[] bytes -> other instanceof byte[] those && Arrays.equals(bytes, those);
            case int[] ints -> other instanceof int[] those && Arrays.equals(ints, those);
            case long[] longs -> other instanceof long[] those && Arrays.equals(longs, those);
            case List<?> list -> other instanceof List<?> those && list.size() == those.size()
                && allEqual(list, those);
            default -> one.equals(other);
        };
    }

    private static boolean allEqual(List<?> one, List<?> other) {
        for (int i = 0; i < one.size(); i++) {
            if (!equal(one.get(i), other.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static String text(Object value) {
        return switch (value) {
            case byte[] bytes -> Arrays.toString(bytes);
            case int[] ints -> Arrays.toString(ints);
            case long[] longs -> Arrays.toString(longs);
            case List<?> list -> list.stream().map(FakeDataContainer::text).toList().toString();
            default -> String.valueOf(value);
        };
    }
}
