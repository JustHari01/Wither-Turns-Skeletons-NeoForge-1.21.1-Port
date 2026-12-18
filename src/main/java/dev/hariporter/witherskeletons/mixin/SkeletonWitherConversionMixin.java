package dev.hariporter.witherskeletons.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LevelEvent;
import net.neoforged.neoforge.event.EventHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The original Fabric feature, adapted to the exact vanilla/NeoForge 1.21.1 lifecycle. */
@Mixin(Skeleton.class)
public abstract class SkeletonWitherConversionMixin extends AbstractSkeleton {
    @Unique private static final String WTS_TIMER_NBT = "WitherSkeletonConversionTime";
    @Unique private static final int WTS_INITIAL_TICKS = 100, WTS_FAILED_RETRY_TICKS = 20, WTS_MAX_STORED_TICKS = 1200;
    @Unique private int wts$remaining = -1;

    protected SkeletonWitherConversionMixin(EntityType<? extends AbstractSkeleton> type, Level level) {
        super(type, level);
    }

    @Inject(method="tick()V",at=@At("TAIL"),require=1,allow=1)
    private void wts$afterVanillaTick(CallbackInfo ci) {
        if (getType()!=EntityType.SKELETON || !(level() instanceof ServerLevel world) || !isAlive() || isRemoved() || isNoAi()) return;
        if (wts$remaining < 0) {
            if (hasEffect(MobEffects.WITHER)) wts$remaining=WTS_INITIAL_TICKS;
            return;
        }
        if (wts$remaining > 0) {
            --wts$remaining;
            return;
        }
        wts$tryWitherReplacement(world);
    }

    @Unique
    private void wts$tryWitherReplacement(ServerLevel world) {
        // Enter a bounded retry state *before* making any Forge event calls.
        // The normal client never receives a new packet or tracked-data schema.
        wts$remaining=WTS_FAILED_RETRY_TICKS;
        if (!EventHooks.canLivingConvert(this,EntityType.WITHER_SKELETON,
            ticks -> wts$remaining=Math.clamp(ticks,1,WTS_MAX_STORED_TICKS))) return;
        if (!isAlive() || isRemoved() || level()!=world || world.getEntity(getUUID())!=this) return;

        WitherSkeleton next=EntityType.WITHER_SKELETON.create(world);
        if (next==null) return;
        next.copyPosition(this);
        next.setBaby(isBaby());
        next.setNoAi(isNoAi());
        if (hasCustomName()) {
            next.setCustomName(getCustomName());
            next.setCustomNameVisible(isCustomNameVisible());
        }
        if (isPersistenceRequired()) next.setPersistenceRequired();
        next.setInvulnerable(isInvulnerable());
        next.setCanPickUpLoot(canPickUpLoot());

        // Mob.convertTo clears source gear before add and ignores add=false in 1.21.1.
        // Preserve the vanilla replacement data but commit only after native add succeeded.
        if (!world.addFreshEntity(next)) return;
        if (next.isRemoved() || world.getEntity(next.getUUID())!=next ||
                !isAlive() || isRemoved() || level()!=world || world.getEntity(getUUID())!=this) {
            // This is only the fresh exact replacement created and added by this method.
            if (!next.isRemoved()) next.discard();
            return;
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            var source=getItemBySlot(slot);
            if (!source.isEmpty()) {
                next.setItemSlot(slot,source.copy());
                next.setDropChance(slot,getEquipmentDropChance(slot));
                source.setCount(0);
            }
        }
        if (isPassenger()) {
            var vehicle=getVehicle();
            stopRiding();
            if (vehicle!=null) next.startRiding(vehicle,true);
        }
        boolean silent=isSilent();
        var pos=blockPosition();
        discard();
        EventHooks.onLivingConvert(this,next);
        if (!silent) world.levelEvent(null,LevelEvent.SOUND_SKELETON_TO_STRAY,pos,0);
    }

    @Inject(method="addAdditionalSaveData(Lnet/minecraft/nbt/CompoundTag;)V",at=@At("TAIL"),require=1,allow=1)
    private void wts$storeTimer(CompoundTag tag,CallbackInfo ci) {
        if (getType()==EntityType.SKELETON) tag.putInt(WTS_TIMER_NBT,wts$remaining);
    }
    @Inject(method="readAdditionalSaveData(Lnet/minecraft/nbt/CompoundTag;)V",at=@At("TAIL"),require=1,allow=1)
    private void wts$readTimer(CompoundTag tag,CallbackInfo ci) {
        if (getType()==EntityType.SKELETON)
            wts$remaining=tag.contains(WTS_TIMER_NBT,Tag.TAG_ANY_NUMERIC)?Math.clamp(tag.getInt(WTS_TIMER_NBT),-1,WTS_MAX_STORED_TICKS):-1;
    }
}
