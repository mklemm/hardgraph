/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.io.UncheckedIOException;
import java.io.InputStream;
import java.io.File;
import java.lang.classfile.*;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.instruction.*;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Build-time and initial class-definition entry points for the lazy hydration transform. */
public final class LazyReferenceEnhancer {
    private static final String MANIFEST = "META-INF/lazy-references.txt";
    private static final ClassDesc OBJECT = ConstantDescs.CD_Object;
    private static final ClassDesc SUPPLIER = ClassDesc.of("java.util.function.Supplier");
    private static final ClassDesc SLOTS = SUPPLIER.arrayType();
    private static final String PREFIX = "$hardgraph$";
    private static final String SLOT_FIELD = PREFIX + "slots";
    private static final String READER = PREFIX + "read$";
    private static final MethodTypeDesc VOID = MethodTypeDesc.of(ConstantDescs.CD_void);
    private static final ClassDesc INTRINSICS = ClassDesc.of("kotlin.jvm.internal.Intrinsics");
    private static final MethodTypeDesc NULL_CHECK = VOID.insertParameterTypes(0, OBJECT, ConstantDescs.CD_String);

    private record Parameter(String field, ClassDesc type, String nullCheckName, boolean lazy) {}

    public static void main(String[] args) throws IOException {
        try {
            enhanceInput(args);
        } catch (IOException | RuntimeException failure) {
            new PlatformDiagnostics().log(System.Logger.Level.ERROR, () -> "Build-time enhancement failed", failure);
            throw failure;
        }
    }

    private static void enhanceInput(String[] args) throws IOException {
        if (args.length != 2 && args.length != 3) throw new IllegalArgumentException(
                "Usage: java LazyReferenceEnhancer.java [manifest] <class-directory-or-jar> <new-output>");
        var explicit = args.length == 3 ? Path.of(args[0]) : null;
        var source = Path.of(args[args.length - 2]).toRealPath();
        var output = Path.of(args[args.length - 1]).toAbsolutePath().normalize();
        var manifest = findManifest(explicit, source).orElseThrow(() -> new IllegalArgumentException(
                "No lazy-reference manifest found in " + source + "!/" + MANIFEST
                        + (explicit == null ? "" : " or at " + explicit)));
        if (output.startsWith(source) || Files.exists(output)) {
            throw new IllegalArgumentException("Use a new output path outside the input: " + output);
        }
        var replacements = new LinkedHashMap<String, byte[]>();
        if (Files.isDirectory(source)) {
            var classFile = classFile(name -> {
                var path = source.resolve(name);
                return Files.isRegularFile(path) ? Files.newInputStream(path) : null;
            });
            for (var entry : manifest.entrySet()) {
                replacements.put(entry.getKey(), enhance(classFile, Files.readAllBytes(source.resolve(entry.getKey())), entry.getValue()));
            }
            try (var paths = Files.walk(source)) {
                for (var path : paths.toList()) {
                    var relative = source.relativize(path);
                    var target = output.resolve(relative);
                    if (Files.isDirectory(path)) Files.createDirectories(target);
                    else {
                        var transformed = replacements.get(relative.toString().replace(File.separatorChar, '/'));
                        if (transformed == null) Files.copy(path, target);
                        else Files.write(target, transformed);
                    }
                }
            }
        } else {
            try (var jar = new JarFile(source.toFile())) {
                var classFile = classFile(name -> {
                    var entry = jar.getJarEntry(name);
                    return entry == null ? null : jar.getInputStream(entry);
                });
                var entries = jar.stream().toList();
                for (var entry : entries) {
                    var name = entry.getName().toUpperCase(Locale.ROOT);
                    if (name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".RSA")
                            || name.endsWith(".DSA") || name.endsWith(".EC") || name.startsWith("META-INF/VERSIONS/"))) {
                        throw new IllegalArgumentException("Signed and multi-release model JARs are unsupported: " + source);
                    }
                }
                for (var requested : manifest.entrySet()) {
                    var entry = jar.getJarEntry(requested.getKey());
                    if (entry == null) throw new IllegalArgumentException("Missing class " + requested.getKey());
                    try (var content = jar.getInputStream(entry)) {
                        replacements.put(requested.getKey(), enhance(classFile, content.readAllBytes(), requested.getValue()));
                    }
                }
                try (var out = new ZipOutputStream(Files.newOutputStream(output))) {
                    for (var entry : entries) {
                        out.putNextEntry(new ZipEntry(entry.getName()));
                        var transformed = replacements.get(entry.getName());
                        if (transformed != null) out.write(transformed);
                        else try (var content = jar.getInputStream(entry)) { content.transferTo(out); }
                        out.closeEntry();
                    }
                }
            }
        }
    }

    @FunctionalInterface
    interface Diagnostics {
        void log(System.Logger.Level level, Supplier<String> message, Throwable failure);
    }

    static final class PlatformDiagnostics implements Diagnostics {
        private final System.Logger logger = System.getLogger("net.codesup.hardgraph.enhancement");

        @Override
        public void log(System.Logger.Level level, Supplier<String> message, Throwable failure) {
            logger.log(level, message, failure);
        }
    }

    static void startAgent(String options, Instrumentation instrumentation, Diagnostics diagnostics) {
        final Map<String, Set<String>> explicit;
        try {
            var path = options == null || options.isBlank() ? null : Path.of(options);
            explicit = path != null && Files.isRegularFile(path) ? readManifest(Files.readAllLines(path)) : null;
            if (path != null && explicit == null) diagnostics.log(System.Logger.Level.WARNING, () -> "Manifest " + path + " was not found; looking in class origins", null);
        } catch (IOException | RuntimeException failure) {
            diagnostics.log(System.Logger.Level.ERROR, () -> "Could not read the configured manifest", failure);
            return;
        }
        instrumentation.addTransformer(new ClassFileTransformer() {
            private final Map<String, Optional<Map<String, Set<String>>>> origins = new ConcurrentHashMap<>();

            @Override
            public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefined,
                                    ProtectionDomain domain, byte[] bytes) {
                if (loader == null || loader == ClassLoader.getPlatformClassLoader() || name == null || redefined != null
                        || domain == null || domain.getCodeSource() == null) return null;
                var origin = domain.getCodeSource().getLocation();
                if (origin == null) return null;
                var manifest = explicit == null ? origins.computeIfAbsent(origin.toExternalForm(), ignored -> originManifest(origin, diagnostics))
                        .orElse(null) : explicit;
                if (manifest == null) return null;
                var requested = manifest.get(name + ".class");
                if (requested == null) return null;
                try {
                    var classFile = classFile(resource -> resource.equals(name + ".class")
                            ? new ByteArrayInputStream(bytes) : loader.getResourceAsStream(resource));
                    var transformed = enhance(classFile, bytes, requested);
                    return transformed == bytes ? null : transformed;
                } catch (RuntimeException | LinkageError failure) {
                    diagnostics.log(System.Logger.Level.ERROR,
                            () -> "Cannot enhance " + name + " from " + origin + " (" + loader.getName() + ")", failure);
                    return null;
                }
            }
        });
    }

    private static Optional<Map<String, Set<String>>> originManifest(URL origin, Diagnostics diagnostics) {
        try {
            if ("file".equals(origin.getProtocol())) {
                var manifest = findManifest(null, Path.of(origin.toURI()));
                if (manifest.isPresent()) return manifest;
            }
            diagnostics.log(System.Logger.Level.WARNING,
                    () -> "No " + MANIFEST + " found at " + origin + "; classes from this origin are unchanged", null);
        } catch (Exception failure) {
            diagnostics.log(System.Logger.Level.ERROR, () -> "Cannot read " + MANIFEST + " at " + origin, failure);
        }
        return Optional.empty();
    }

    private static Optional<Map<String, Set<String>>> findManifest(Path explicit, Path source) throws IOException {
        if (explicit != null && Files.isRegularFile(explicit)) {
            return Optional.of(readManifest(Files.readAllLines(explicit)));
        }
        if (Files.isDirectory(source)) {
            var path = source.resolve(MANIFEST);
            return Files.isRegularFile(path) ? Optional.of(readManifest(Files.readAllLines(path))) : Optional.empty();
        }
        try (var jar = new JarFile(source.toFile())) {
            var entry = jar.getJarEntry(MANIFEST);
            if (entry == null) return Optional.empty();
            try (var reader = new BufferedReader(new InputStreamReader(jar.getInputStream(entry), StandardCharsets.UTF_8))) {
                var lines = new ArrayList<String>();
                for (String line; (line = reader.readLine()) != null;) lines.add(line);
                return Optional.of(readManifest(lines));
            }
        }
    }

    private static Map<String, Set<String>> readManifest(List<String> lines) {
        var manifest = new LinkedHashMap<String, Set<String>>();
        for (var line : lines) {
            var entry = line.strip();
            if (entry.isEmpty() || entry.startsWith("#")) continue;
            if (!entry.matches("[\\p{L}_$][\\p{L}\\p{N}_$]*(\\.[\\p{L}_$][\\p{L}\\p{N}_$]*)*#[\\p{L}_$][\\p{L}\\p{N}_$]*")) {
                throw new IllegalArgumentException("Expected binary.class.Name#property: " + entry);
            }
            var parts = entry.split("#");
            manifest.computeIfAbsent(parts[0].replace('.', '/') + ".class", unused -> new LinkedHashSet<>()).add(parts[1]);
        }
        return manifest;
    }

    @FunctionalInterface
    private interface ClassResource {
        InputStream open(String name) throws IOException;
    }

    private static ClassFile classFile(ClassResource resource) {
        var resolver = ClassHierarchyResolver.ofResourceParsing(type -> {
            var descriptor = type.descriptorString();
            var name = descriptor.substring(1, descriptor.length() - 1) + ".class";
            try {
                return resource.open(name);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }).orElse(ClassHierarchyResolver.ofResourceParsing(LazyReferenceEnhancer.class.getClassLoader())).cached();
        return ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(resolver));
    }

    private static byte[] enhance(ClassFile classFile, byte[] bytes, Set<String> requested) {
        var model = classFile.parse(bytes);
        var owner = model.thisClass().asSymbol();
        var fields = new HashMap<String, FieldModel>();
        for (var field : model.fields()) fields.put(field.fieldName().stringValue(), field);
        var metadata = model.findAttribute(Attributes.runtimeVisibleAnnotations())
                .map(RuntimeVisibleAnnotationsAttribute::annotations).orElse(List.of());
        if (!model.flags().has(java.lang.reflect.AccessFlag.FINAL)
                || !model.superclass().orElseThrow().asSymbol().equals(OBJECT)
                || model.findAttribute(Attributes.nestHost()).isPresent()
                || model.findAttribute(Attributes.nestMembers()).isPresent()
                || metadata.stream().noneMatch(a -> a.className().equalsString("Lkotlin/Metadata;"))
                || model.methods().stream().noneMatch(m -> m.methodName().equalsString("copy"))) {
            throw unsupported(owner, "expected a final Kotlin data class extending Object");
        }
        var constructors = model.methods().stream()
                .filter(m -> m.methodName().equalsString("<init>") && !m.flags().has(java.lang.reflect.AccessFlag.SYNTHETIC)
                        && !m.methodTypeSymbol().parameterList().isEmpty())
                .toList();
        if (constructors.size() != 1) throw unsupported(owner, "expected one ordinary constructor");
        var primary = constructors.getFirst();
        var parameters = verifyConstructor(owner, primary, fields, requested);
        var lazyFields = new HashMap<String, Parameter>();
        for (var parameter : parameters) if (parameter.lazy()) lazyFields.put(parameter.field(), parameter);
        var hydrationType = primary.methodTypeSymbol().insertParameterTypes(parameters.size(), SLOTS);
        if (fields.keySet().stream().anyMatch(name -> name.startsWith(PREFIX))
                || model.methods().stream().anyMatch(method -> method.methodName().stringValue().startsWith(PREFIX))) {
            var storage = fields.get(SLOT_FIELD);
            if (storage != null && storage.fieldTypeSymbol().equals(SLOTS)
                    && storage.flags().has(java.lang.reflect.AccessFlag.SYNTHETIC)
                    && hasSyntheticMethod(model, "<init>", hydrationType)
                    && parameters.stream().filter(Parameter::lazy).allMatch(p ->
                            hasSyntheticMethod(model, READER + p.field(), MethodTypeDesc.of(p.type())))) {
                return bytes;
            }
            throw unsupported(owner, "existing enhancer members do not cover the requested properties");
        }
        if (model.methods().stream().anyMatch(m -> m.methodName().equalsString("<init>")
                && m.methodTypeSymbol().equals(hydrationType))) {
            throw unsupported(owner, "hydration constructor signature already exists");
        }
        var transformed = classFile.transformClass(model, new ClassTransform() {
            @Override
            public void accept(ClassBuilder builder, ClassElement element) {
                if (element instanceof MethodModel method && method.code().isPresent()) {
                    builder.transformMethod(method, MethodTransform.transformingCode((code, instruction) -> {
                        if (instruction instanceof FieldInstruction field && field.opcode() == Opcode.GETFIELD
                                && field.owner().asSymbol().equals(owner)
                                && lazyFields.containsKey(field.name().stringValue())) {
                            code.invokevirtual(owner, READER + field.name().stringValue(), MethodTypeDesc.of(field.typeSymbol()));
                        } else code.with(instruction);
                    }));
                } else builder.with(element);
            }

            @Override
            public void atEnd(ClassBuilder builder) {
                builder.withField(SLOT_FIELD, SLOTS, ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
                for (int i = 0; i < parameters.size(); i++) {
                    var parameter = parameters.get(i);
                    if (parameter.lazy()) addReader(builder, owner, parameter, i);
                }
                builder.withMethodBody("<init>", hydrationType, ClassFile.ACC_PRIVATE | ClassFile.ACC_SYNTHETIC,
                        code -> hydrate(code, owner, parameters));
            }
        });
        return transformed;
    }

    private static boolean hasSyntheticMethod(ClassModel model, String name, MethodTypeDesc type) {
        return model.methods().stream().anyMatch(m -> m.methodName().equalsString(name)
                && m.methodTypeSymbol().equals(type) && m.flags().has(java.lang.reflect.AccessFlag.SYNTHETIC));
    }

    private static List<Parameter> verifyConstructor(ClassDesc owner, MethodModel method,
            Map<String, FieldModel> fields, Set<String> requested) {
        var types = method.methodTypeSymbol().parameterList();
        var code = method.code().orElseThrow();
        var instructions = code.elementList().stream().filter(Instruction.class::isInstance)
                .map(Instruction.class::cast).toList();
        int cursor = 0;
        var checks = new HashMap<Integer, String>();
        while (cursor + 2 < instructions.size()
                && instructions.get(cursor) instanceof LoadInstruction load && load.typeKind() == TypeKind.REFERENCE
                && instructions.get(cursor + 1) instanceof ConstantInstruction constant
                && constant.constantValue() instanceof String name
                && isCall(instructions.get(cursor + 2), Opcode.INVOKESTATIC, INTRINSICS, "checkNotNullParameter", NULL_CHECK)) {
            if (checks.put(load.slot(), name) != null) throw unsupported(owner, "duplicate null check");
            cursor += 3;
        }
        if (!code.exceptionHandlers().isEmpty() || instructions.size() != cursor + 3 + 3 * types.size()
                || !loads(instructions.get(cursor), 0, TypeKind.REFERENCE)
                || !isCall(instructions.get(cursor + 1), Opcode.INVOKESPECIAL, OBJECT, "<init>", VOID)
                || instructions.getLast().opcode() != Opcode.RETURN) {
            throw unsupported(owner, "primary constructor must only check and assign its parameters");
        }
        cursor += 2;
        int local = 1;
        var parameters = new ArrayList<Parameter>();
        var seen = new HashSet<String>();
        for (var type : types) {
            var kind = TypeKind.from(type).asLoadable();
            if (!loads(instructions.get(cursor), 0, TypeKind.REFERENCE) || !loads(instructions.get(cursor + 1), local, kind)
                    || !(instructions.get(cursor + 2) instanceof FieldInstruction field)
                    || field.opcode() != Opcode.PUTFIELD || !field.owner().asSymbol().equals(owner)
                    || !field.typeSymbol().equals(type)) {
                throw unsupported(owner, "constructor assignments must match parameter order");
            }
            var name = field.name().stringValue();
            var declaration = fields.get(name);
            var lazy = requested.contains(name);
            if (declaration == null || !seen.add(name)
                    || lazy && (kind != TypeKind.REFERENCE
                            || !declaration.flags().has(java.lang.reflect.AccessFlag.PRIVATE)
                            || !declaration.flags().has(java.lang.reflect.AccessFlag.FINAL))) {
                throw unsupported(owner, "invalid constructor field " + name);
            }
            var check = checks.remove(local);
            if (check != null && (!check.equals(name) || kind != TypeKind.REFERENCE)) {
                throw unsupported(owner, "unexpected null check for " + name);
            }
            parameters.add(new Parameter(name, type, check, lazy));
            local += kind.slotSize();
            cursor += 3;
        }
        if (!checks.isEmpty() || !seen.containsAll(requested)) {
            throw unsupported(owner, "manifest properties must have constructor backing fields: " + requested);
        }
        return parameters;
    }

    private static boolean loads(Instruction instruction, int slot, TypeKind kind) {
        return instruction instanceof LoadInstruction load && load.slot() == slot && load.typeKind() == kind;
    }

    private static boolean isCall(Instruction instruction, Opcode opcode, ClassDesc owner, String name, MethodTypeDesc type) {
        return instruction instanceof InvokeInstruction call && call.opcode() == opcode
                && call.owner().asSymbol().equals(owner) && call.name().equalsString(name) && call.typeSymbol().equals(type);
    }

    private static void addReader(ClassBuilder builder, ClassDesc owner, Parameter parameter, int index) {
        builder.withMethodBody(READER + parameter.field(), MethodTypeDesc.of(parameter.type()),
                ClassFile.ACC_PRIVATE | ClassFile.ACC_SYNTHETIC, code -> {
                    var eager = code.newLabel();
                    var empty = code.newLabel();
                    code.aload(0).getfield(owner, SLOT_FIELD, SLOTS).ifnull(eager);
                    code.aload(0).getfield(owner, SLOT_FIELD, SLOTS).loadConstant(index).aaload().dup().ifnull(empty);
                    code.invokeinterface(SUPPLIER, "get", MethodTypeDesc.of(OBJECT)).checkcast(parameter.type()).areturn();
                    code.labelBinding(empty).pop();
                    code.labelBinding(eager).aload(0).getfield(owner, parameter.field(), parameter.type()).areturn();
                });
    }

    private static void hydrate(CodeBuilder code, ClassDesc owner, List<Parameter> parameters) {
        int slots = code.parameterSlot(parameters.size());
        for (int index = 0; index < parameters.size(); index++) {
            var parameter = parameters.get(index);
            if (parameter.nullCheckName() == null) continue;
            var deferred = code.newLabel();
            if (parameter.lazy()) code.aload(slots).loadConstant(index).aaload().ifnonnull(deferred);
            code.aload(code.parameterSlot(index)).ldc(parameter.nullCheckName())
                    .invokestatic(INTRINSICS, "checkNotNullParameter", NULL_CHECK);
            code.labelBinding(deferred);
        }
        code.aload(0).invokespecial(OBJECT, "<init>", VOID);
        for (int index = 0; index < parameters.size(); index++) {
            var parameter = parameters.get(index);
            code.aload(0).loadLocal(TypeKind.from(parameter.type()).asLoadable(), code.parameterSlot(index))
                    .putfield(owner, parameter.field(), parameter.type());
        }
        code.aload(0).aload(slots).putfield(owner, SLOT_FIELD, SLOTS).return_();
    }

    private static IllegalArgumentException unsupported(ClassDesc owner, String reason) {
        return new IllegalArgumentException("Cannot enhance " + owner.displayName() + ": " + reason);
    }
}
