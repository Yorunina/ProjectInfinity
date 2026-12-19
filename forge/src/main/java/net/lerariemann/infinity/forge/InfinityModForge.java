package net.lerariemann.infinity.forge;

import dev.architectury.platform.Platform;
import dev.architectury.platform.forge.EventBuses;
import net.lerariemann.infinity.InfinityMod;
import net.lerariemann.infinity.access.MobEntityAccess;
import net.lerariemann.infinity.compat.CreateCompat;
import net.lerariemann.infinity.compat.forge.CanaryCompat;
import net.lerariemann.infinity.compat.forge.RadiumCompat;
import net.lerariemann.infinity.forge.client.InfinityModForgeClient;
import net.lerariemann.infinity.registry.core.*;
import net.lerariemann.infinity.registry.var.ModStats;
import net.lerariemann.infinity.util.InfinityMethods;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.world.World;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLDedicatedServerSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

import java.util.UUID;

import static net.lerariemann.infinity.util.InfinityMethods.isCreateLoaded;

@Mod(InfinityMod.MOD_ID)
public final class InfinityModForge {
    private static final UUID DIM_SEED_GRAVITY_UUID = UUID.fromString("81db4c5d-349d-4ea1-9297-9f39e752790f");

    public InfinityModForge() {
        FMLJavaModLoadingContext context = FMLJavaModLoadingContext.get();
        // Register compat file ASAP to prevent a Canary crash.
        if (Platform.isModLoaded("canary"))
            CanaryCompat.writeCompatFile();
        // Register compat file ASAP to prevent a Radium crash.
        if (Platform.isModLoaded("radium"))
            RadiumCompat.writeCompatFile();
        // Submit our event bus to let Architectury API register our content on the right time.
        EventBuses.registerModEventBus(InfinityMod.MOD_ID, context.getModEventBus());
        IEventBus eventBus = context.getModEventBus();
        // Run our common setup.
        InfinityMod.init();
        // Run our client setup.
        if (FMLEnvironment.dist == Dist.CLIENT)
            InfinityModForgeClient.initializeClient(context, eventBus);
        // Run any remaining Forge specific tasks.
        eventBus.addListener(InfinityModForge::registerSpawns);
        eventBus.addListener(InfinityModForge::commonSetup);
        MinecraftForge.EVENT_BUS.addListener(InfinityModForge::sliderSpamFix);
        MinecraftForge.EVENT_BUS.addListener(InfinityModForge::applyDimSeedGravity);

    }

    @SubscribeEvent
    public static void registerSpawns(FMLDedicatedServerSetupEvent event) {
        ModEntities.registerSpawnRestrictions();
    }

    @SubscribeEvent
    public static void sliderSpamFix(MobSpawnEvent event) {
        if (InfinityMethods.isBiomeInfinity(event.getLevel(), event.getEntity().getBlockPos())) {
            ((MobEntityAccess)event.getEntity()).infinity$setPersistent(false);
        }
    }

    @SubscribeEvent
    public static void applyDimSeedGravity(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof LivingEntity entity))
            return;
        World world = entity.getWorld();

        EntityAttributeInstance gravity = entity.getAttributeInstance(ForgeMod.ENTITY_GRAVITY.get());
        if (gravity == null)
            return;

        gravity.removeModifier(DIM_SEED_GRAVITY_UUID);
        if (!world.getRegistryKey().getValue().getNamespace().equals(InfinityMod.MOD_ID)
                || !world.getRegistryKey().getValue().getPath().startsWith("pregen_"))
            return;

        double scale = ((net.lerariemann.infinity.access.InfinityOptionsAccess) world).infinity$getOptions().getMavity();
        if (scale != 1.0)
            gravity.addTemporaryModifier(new EntityAttributeModifier(
                    DIM_SEED_GRAVITY_UUID, "DimSeedGravity", scale - 1.0,
                    EntityAttributeModifier.Operation.MULTIPLY_TOTAL));
    }

    @SubscribeEvent
    public static void commonSetup(FMLCommonSetupEvent event) {
        ModStats.load();
        ModBlocks.registerFlammableBlocks();
        if (isCreateLoaded())
            CreateCompat.register();
    }
}
