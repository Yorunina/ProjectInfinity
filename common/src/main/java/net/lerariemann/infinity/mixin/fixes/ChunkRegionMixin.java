package net.lerariemann.infinity.mixin.fixes;

import net.lerariemann.infinity.util.InfinityMethods;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.ChunkRegion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkRegion.class)
public class ChunkRegionMixin {
    @Shadow @Final private ServerWorld world;
    @Shadow @Final private Chunk centerPos;

    /* Silencing unnecessary log spam. */
    @Inject(method = "isValidForSetBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Util;error(Ljava/lang/String;)V"), cancellable = true)
    private void injected(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(false);
    }

    /* Random trees can sample BlockPos values far outside the 3x3 generation window.
     * Vanilla throws there; return the chunk being generated instead so foliage checks fail closed. */
    @Inject(method = "getChunk(IILnet/minecraft/world/chunk/ChunkStatus;Z)Lnet/minecraft/world/chunk/Chunk;", at = @At("HEAD"), cancellable = true)
    private void infinity$returnCenterChunkIfOutOfBounds(int chunkX, int chunkZ, ChunkStatus leastStatus, boolean create, CallbackInfoReturnable<Chunk> cir) {
        if (!create) {
            return;
        }
        ChunkRegion region = (ChunkRegion) (Object) this;
        if (region.isChunkLoaded(chunkX, chunkZ) || !InfinityMethods.isInfinity(this.world)) {
            return;
        }
        cir.setReturnValue(this.centerPos);
    }
}
