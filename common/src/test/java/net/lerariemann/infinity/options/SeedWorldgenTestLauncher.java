package net.lerariemann.infinity.options;

import net.fabricmc.loader.impl.transformer.PackageAccessFixer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;

/** Yarn rearranges vanilla packages. Apply Fabric's dev access fix without launching Minecraft. */
public final class SeedWorldgenTestLauncher {
    public static void premain(String args, Instrumentation instrumentation) {
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
                                    ProtectionDomain domain, byte[] bytes) {
                if (name == null || (!name.startsWith("net/minecraft/") && !name.startsWith("com/mojang/blaze3d/"))) {
                    return null;
                }
                var source = new ClassReader(bytes);
                var target = new ClassWriter(source, 0);
                source.accept(new PackageAccessFixer(Opcodes.ASM9, target), 0);
                return target.toByteArray();
            }
        });
    }
}