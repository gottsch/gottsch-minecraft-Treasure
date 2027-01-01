/*
 * This file is part of Treasure2.
 * Copyright (c) 2025 Mark Gottschling (gottsch)
 *
 * Treasure2 is free software: you can redistribute it and/or modify
 * it under the terms of the Open Software Licence 3.0.
 *
 * Treasure2 is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * Open Software Licence 3.0 for more details.
 *
 * You should have received a copy of the Open Software Licence
 * along with Treasure2. If not, see <https://www.tldrlegal.com/license/open-software-licence-3-0>.
 */
package mod.gottsch.forge.treasure2.core.item;

import mod.gottsch.forge.gottschcore.random.RandomHelper;
import mod.gottsch.forge.gottschcore.world.WorldInfo;
import mod.gottsch.forge.treasure2.Treasure;
import mod.gottsch.forge.treasure2.core.block.AbstractTreasureChestBlock;
import mod.gottsch.forge.treasure2.core.block.ITreasureChestBlockProxy;
import mod.gottsch.forge.treasure2.core.block.entity.AbstractTreasureChestBlockEntity;
import mod.gottsch.forge.treasure2.core.block.entity.ITreasureChestBlockEntity;
import mod.gottsch.forge.treasure2.core.capability.DurabilityCapability;
import mod.gottsch.forge.treasure2.core.capability.IDurabilityHandler;
import mod.gottsch.forge.treasure2.core.capability.TreasureCapabilities;
import mod.gottsch.forge.treasure2.core.config.Config;
import mod.gottsch.forge.treasure2.core.item.effects.IKeyEffects;
import mod.gottsch.forge.treasure2.core.lock.LockState;
import mod.gottsch.forge.treasure2.core.rarity.IRarity;
import mod.gottsch.forge.treasure2.core.rarity.TreasureRarities;
import mod.gottsch.forge.treasure2.core.registry.RarityTagAssociationRegistry;
import mod.gottsch.forge.treasure2.core.util.LangUtil;
import mod.gottsch.forge.treasure2.core.util.ModUtil;
import mod.gottsch.forge.treasure2.core.util.ShareTagUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import static mod.gottsch.forge.treasure2.core.capability.TreasureCapabilities.DURABILITY;

/**
 * 
 * @author Mark Gottschling on Jan 11, 2018
 *
 */
public class KeyItem extends Item implements IKeyEffects {
	public static final int DEFAULT_MAX_USES = 25;
	public static final String DURABILITY_TAG = "treasure2:durability";

	/*
	 * The category that the key belongs to
	 */
	private KeyLockCategory category;

	/*
	 * Is the key craftable
	 */
	private boolean craftable;

	/*
	 * Can the key break attempting to unlock a lock
	 */
	private boolean breakable;

	/*
	 * Can the key take damage and lose durability
	 */
//	private boolean damageable;

	/*
	 * The probability of a successful unlocking
	 */
	private double successProbability;

	/*
	 * A list of predicates that determine if a key fits into a lock.
	 */
	private List<BiPredicate<Level, LockItem >> fitsLock;
	
	/*
	 * A list of predicates that determine if a key will break a lock.
	 */
	private List<Predicate<LockItem >> breaksLock;

	/*
	 * The default (dynamic) durability of the item.
	 * This value should be changed during LevelEvent.load event to equal
	 * the value specified in the config.
	 */
	private int durability = Integer.MIN_VALUE;

	/**
	 * 
	 * @param properties
	 */
	public KeyItem(Item.Properties properties) {
		this(properties, DEFAULT_MAX_USES);
	}

	/**
	 *
	 * @param properties
	 * @param durability
	 */
	public KeyItem(Item.Properties properties, int durability) {
		super(properties.defaultDurability(durability));//.defaultDurability(DEFAULT_MAX_USES));
		setCategory(KeyLockCategory.ELEMENTAL);
		setBreakable(true);
		setCraftable(false);
		setSuccessProbability(90D);
		setDurability(durability);
	}

	@Override
	public ICapabilityProvider initCapabilities(ItemStack stack, CompoundTag nbt) {
		DurabilityCapability provider = new DurabilityCapability();
		LazyOptional<IDurabilityHandler> cap = provider.getCapability(TreasureCapabilities.DURABILITY, null);
		cap.ifPresent(c -> {
			// to be overridden during LevelEvent.load event
			c.setDefaultDurability(this.getDurability());
		});
		return provider;
	}

	/**
	 * NOTE getShareTag() and readShareTag() are required to sync item capabilities server -> client. I needed this when holding charms in hands and then swapping hands
	 * or having the client update when the Anvil GUI is open.
	 */
	@Override
	public CompoundTag getShareTag(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		// NOTE the share tag becomes the client stack's tag, so start from a copy of the stack's own tag
		// and keep the capability data under one sub-key without mutating the stack's live tag.
		CompoundTag capabilities = new CompoundTag();
		stack.getCapability(DURABILITY).ifPresent(handler -> {
			ShareTagUtil.put(capabilities, DURABILITY_TAG, handler.save());
		});
		return ShareTagUtil.create(stack, capabilities);
	}

	@Override
	public void readShareTag(ItemStack stack, @Nullable CompoundTag tag) {
		if (stack == null) {
			return;
		}
		// Load durability capability before super.readShareTag so ItemStack.setTag sees the synced
		// isInfinite() state when Forge checks Item.isDamageable(stack).
		CompoundTag capabilities = ShareTagUtil.getCapabilities(tag);
		if (capabilities.contains(DURABILITY_TAG, Tag.TAG_COMPOUND)) {
			stack.getCapability(DURABILITY).ifPresent(handler -> {
				handler.load(capabilities.get(DURABILITY_TAG));
			});
		} else if (tag != null && tag.contains(DURABILITY_TAG, Tag.TAG_COMPOUND)) {
			// fallback for legacy share tags that stored durability directly at the top level
			stack.getCapability(DURABILITY).ifPresent(handler -> {
				handler.load(tag.get(DURABILITY_TAG));
			});
		}

		super.readShareTag(stack, ShareTagUtil.getStackTag(tag));
	}

	/**
	 * Format:
	 * 		Item Name (vanilla minecraft)
	 * 		Rarity: [...]  [color = Gold] 
	 * 		Category:  [...] [color = Gold]
	 * 		Uses Remaining: [n]
	 * 		Max Uses: [n] [color = Gold]
	 * 		Breakable: [Yes | No] [color = Dark Red | Green]
	 * 		Craftable: [Yes | No] [color = Green | Dark Red]
	 * 	 	Damageable: [Yes | No] [color = Dark Red | Green]
	 */
	@Override
	public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
//		Treasure.LOGGER.debug("appendHoverText damage -> {}", stack.getDamageValue());
		// TODO this optional probably can be better written
		if (stack.getCapability(DURABILITY).isPresent()) {
			stack.getCapability(DURABILITY).ifPresent(cap -> {
				if (cap.isInfinite()) {
					tooltip.add(Component.translatable(LangUtil.tooltip("cap.durability.amount.infinite")));
				}
				else {
					tooltip.add(Component.translatable(LangUtil.tooltip("cap.durability.amount"), cap.durability(stack.getItem()) - stack.getDamageValue(), cap.durability(stack.getItem())));
				}
			});
		}
		else {
			tooltip.add(Component.translatable(LangUtil.tooltip("cap.durability.amount"), /*stack.getMaxDamage() - stack.getDamageValue()*/"whaat", getDurability()));
		}

		tooltip.add(Component.translatable(LangUtil.tooltip("key_lock.rarity"), ChatFormatting.BLUE + Component.translatable(getRarity(Minecraft.getInstance().level.registryAccess()).getName().toLowerCase()).getString().toUpperCase() ));
		tooltip.add(Component.translatable(LangUtil.tooltip("key_lock.category"), ChatFormatting.GOLD + Component.translatable(getCategory().toString().toLowerCase()).getString().toUpperCase()));

		LangUtil.appendAdvancedHoverText(tooltip, tt -> {
			
			// is breakable tooltip
			MutableComponent breakable = null;
			if (isBreakable()) {
				breakable = Component.translatable(LangUtil.tooltip("boolean.yes")).withStyle(ChatFormatting.DARK_RED);
			}
			else {
				breakable = Component.translatable(LangUtil.tooltip("boolean.no")).withStyle(ChatFormatting.GREEN);
			}
			tooltip.add(
					Component.translatable(LangUtil.tooltip("key_lock.breakable"), breakable));

			MutableComponent craftable = null;
			if (isCraftable()) {
				craftable = Component.translatable(LangUtil.tooltip("boolean.yes")).withStyle(ChatFormatting.GREEN);
			}
			else {
				craftable = Component.translatable(LangUtil.tooltip("boolean.no")).withStyle(ChatFormatting.DARK_RED);
			}
			tooltip.add(Component.translatable(LangUtil.tooltip("key_lock.craftable"), craftable));
		
			appendHoverSpecials(stack, level, tooltip, flag);
			appendHoverExtras(stack, level, tooltip, flag);
		});
		// NOTE adding curse here makes it unremovable.
		// TODO adding curse AFTER the HOLD lambda only adds it once to the tooltip.
		// if added BEFORE, like in initCapabilities(), it is added twice to the tooltip
		// TEMP fix for double Curses displayed
		appendCurse(stack, tooltip);
	}

	public void appendCurse(ItemStack stack, List<Component> tooltip) {

	}

	public  void appendHoverSpecials(ItemStack stack, Level worldIn, List<Component> tooltip, TooltipFlag flag) {
	}
	
	public void appendHoverExtras(ItemStack stack, Level worldIn, List<Component> tooltip, TooltipFlag flag) {
	}

	/**
	 * Queries the percentage of the 'Durability' bar that should be drawn.
	 *
	 * @param stack The current ItemStack
	 * @return 
	 * @return 0.0 for 100% (no damage / full bar), 1.0 for 0% (fully damaged / empty bar)
	 */
	@Override
	public int getBarWidth(ItemStack stack) {
		return stack.getCapability(DURABILITY).map(handler -> {
			return Math.round(13.0F - (float)stack.getDamageValue() * 13.0F / (float)handler.durability(stack.getItem()));
		}).orElse(Math.round(13.0F - (float)stack.getDamageValue() * 13.0F / (float)this.getDurability()));
	}

	@Override
	public int getBarColor(ItemStack stack) {
		float stackMaxDamage = stack.getCapability(DURABILITY).map(handler -> handler.durability(stack.getItem())).orElse(this.getDurability());
		//this.getMaxDamage(stack);
		float f = Math.max(0.0F, (stackMaxDamage - (float)stack.getDamageValue()) / stackMaxDamage);
		return Mth.hsvToRgb(f / 3.0F, 1.0F, 1.0F);
	}

	/**
	 * 
	 */
	@Override
	public boolean isValidRepairItem(ItemStack itemToRepair, ItemStack resourceItem) {
		return resourceItem.getItem() == this || super.isValidRepairItem(itemToRepair, resourceItem);
	}

	@Override
	public InteractionResult useOn(UseOnContext context) {
		// exit if on the client
		if (WorldInfo.isClientSide(context.getLevel())) {			
			return InteractionResult.FAIL;
		}

		BlockPos chestPos = context.getClickedPos();
		BlockState state = context.getLevel().getBlockState(chestPos);
		Block block = state.getBlock();

		// test if the block is a chest proxy (ex. multiple block chests like Wither Chest)
		if (block instanceof ITreasureChestBlockProxy) {
			chestPos = ((ITreasureChestBlockProxy)block).getChestPos(chestPos);
			state = context.getLevel().getBlockState(chestPos);
			block = state.getBlock();
		}

		// determine if block at pos is a treasure chest
		if (block instanceof AbstractTreasureChestBlock) {
			// get the tile entity
			BlockEntity blockEntity = context.getLevel().getBlockEntity(chestPos);
			if (blockEntity == null || !(blockEntity instanceof ITreasureChestBlockEntity)) {
				Treasure.LOGGER.warn("null or incorrect blockEntity");
				return InteractionResult.FAIL;
			}
			ITreasureChestBlockEntity chestBlockEntity = (ITreasureChestBlockEntity)blockEntity;

			// determine if chest is locked
			if (!chestBlockEntity.hasLocks()) {
				return InteractionResult.SUCCESS;
			}

			try {
				ItemStack heldItemStack = context.getPlayer().getItemInHand(context.getHand());
				boolean breakKey = true;
				boolean fitsLock = false;
				LockState lockState = null;
				boolean isKeyBroken = false;
				// check if this key is one that opens a lock (only first lock that key fits is unlocked).
				lockState = fitsFirstLock(context.getLevel(), chestBlockEntity.getLockStates());
				if (lockState != null) {
					fitsLock = true;
				}

				if (fitsLock) {
					breakKey = useKeyOnLock(context, block, state, chestPos, chestBlockEntity, lockState);
				}

				IDurabilityHandler cap = heldItemStack.getCapability(DURABILITY).orElseThrow(IllegalStateException::new);
				
				// check key's breakability
				if (breakKey) {
					Treasure.LOGGER.debug("breakKey -> {}", breakKey);
					if (!context.getPlayer().isCreative() && (isBreakable() || anyLockBreaksKey(chestBlockEntity.getLockStates(), this)) && Config.SERVER.keysAndLocks.enableKeyBreaks.get()) {
						Treasure.LOGGER.debug("is breakable -> {}", isBreakable());
						// this damage block is considering if a key has been merged with another key.
						// it is only 'breaking' 1 key's worth of damage
						// ex k1(1/10d) + k2(0/10d) = k3(1/20d), only apply 9 damage
						// so k3 = (10/20d) ie 1 key's worth damage was applied.
//						8/20/2024:
//						int durability = cap.durability(heldItemStack.getItem());

						// get the default durability of of the item
						int durability = getDurability();
						int damage = heldItemStack.getDamageValue() + (durability - (heldItemStack.getDamageValue() % durability));

						heldItemStack.setDamageValue(damage);
						Treasure.LOGGER.debug("damaging key -> {}", heldItemStack.getDamageValue());
						if (heldItemStack.getDamageValue() >= cap.durability(heldItemStack.getItem())) {
							// break key;
							heldItemStack.shrink(1);
						}

						// do effects
						doKeyBreakEffects(context.getLevel(), context.getPlayer(), chestPos);

						// flag the key as broken
						isKeyBroken = true;
					}
					else if (!fitsLock) {
						doKeyNotFitEffects(context.getLevel(), context.getPlayer(), chestPos);
					}
					else {
						doKeyUnableToUnlockEffects(context.getLevel(), context.getPlayer(), chestPos);
					}						
				}

				// user attempted to use key - increment the damage
				if (!context.getPlayer().isCreative() && isDamageable(heldItemStack) && !isKeyBroken) {
					heldItemStack.setDamageValue(heldItemStack.getDamageValue() + 1);
					Treasure.LOGGER.debug("damaging key -> {}", heldItemStack.getDamageValue());

					if (heldItemStack.getDamageValue() >= cap.durability(heldItemStack.getItem())) {
						heldItemStack.shrink(1);
					}
				}
			} catch (Exception e) {
				Treasure.LOGGER.error("error: ", e);
			}			
		}		

		return super.useOn(context);
	}

	/**
	 *
	 * @param context the original context.
	 * @param block the calculated block. takes into account use of proxy blocks.
	 * @param state the calculated state. takes into account use of proxy blocks.
	 * @param chestPos the calculated chestPos. takes into account use of proxy blocks.
	 * @param blockEntity the calculated block entity. takes into account use of proxy blocks.
	 * @param lockState the lock state.
	 * @return a boolean value to indicate whether the key should be broken
	 */
	protected boolean useKeyOnLock(UseOnContext context, Block block, BlockState state, BlockPos chestPos, ITreasureChestBlockEntity blockEntity, LockState lockState) {
		if (unlock(context.getLevel(), lockState.getLock())) {
			// unlock the lock
			doUnlock(context, blockEntity, lockState);

			if (!state.getValue(AbstractTreasureChestBlock.DISCOVERED)) {
				blockEntity = ((AbstractTreasureChestBlock) block).discovered((AbstractTreasureChestBlockEntity) blockEntity, state, context.getLevel(), chestPos, context.getPlayer());
			}

			// update the client
			blockEntity.sendUpdates();

			// don't break the key
			return false;
		}
		// default break the key
		return true;
	}

	/**
	 * 
	 * @param context
	 * @param chestTileEntity
	 * @param lockState
	 */
	public void doUnlock(UseOnContext context, ITreasureChestBlockEntity chestTileEntity, LockState lockState) {
		LockItem lock = lockState.getLock();		
		lock.doUnlock(context.getLevel(), context.getPlayer(), context.getClickedPos(), lockState);

		if (!breaksLock(lock)) {
			// spawn the lock
			lock.dropLock(context.getLevel(), context.getClickedPos());
		}
	}

	/**
	 * This method is a secondary check against a lock item.
	 * Add predicates to the fistsLock list to overrule LockItem.acceptsKey()
	 *  if this is a key with special abilities.
	 * @param lockItem
	 * @return
	 */
	public boolean fitsLock(Level level, LockItem lockItem) {
		if (getFitsLock() == null || getFitsLock().isEmpty()) {
			return false;
		}
		for (BiPredicate<Level, LockItem> p : this.getFitsLock()) {
			boolean result = p.test(level, lockItem);
			if (!result) {
				return false;
			}
		}
		return true;
	}

	/**
	 * 
	 * @param lockStates
	 * @return
	 */
	public LockState  fitsFirstLock(Level level, List<LockState> lockStates) {
		LockState lockState = null;
		// check if this key is one that opens a lock (only first lock that key fits is unlocked).
		for (LockState ls : lockStates) {
			if (ls.getLock() != null) {
				lockState = ls;
				if (lockState.getLock().acceptsKey(this) || fitsLock(level, lockState.getLock())) {
					return ls;
				}
			}
		}
		return null; // <-- TODO should return EMPTY_LOCKSTATE
	}

	/**
	 * 
	 * @param lockItem
	 * @return
	 */
	public boolean unlock(Level level, LockItem lockItem) {
		if (lockItem.acceptsKey(this) || fitsLock(level, lockItem)) {
			Treasure.LOGGER.debug("lock -> {} accepts key -> {}", ModUtil.getName(lockItem), ModUtil.getName(this));
			if (RandomHelper.checkProbability(new Random(), this.getSuccessProbability())) {
				Treasure.LOGGER.debug("unlock attempt met probability");
				return true;
			}
		}
		return false;
	}

	/**
	 * 
	 * @param lockItem
	 * @return
	 */
    public boolean breaksLock(LockItem lockItem) {
		if (getBreaksLock() == null || getBreaksLock().isEmpty()) {
			return false;
		}
		for (Predicate<LockItem> p : this.getBreaksLock()) {
			boolean result = p.test(lockItem);
			if (!result) {
				return false;
			}
		}
		return true;
    }

	/**
	 * 
	 * @param lockStates
	 * @param key
	 * @return
	 */
	public boolean anyLockBreaksKey(List<LockState> lockStates, KeyItem key) {
		for (LockState ls : lockStates) {
			if (ls.getLock() != null) {
				if (ls.getLock().breaksKey(key)) {
					return true;
				}				
			}
		}
		return false;
	}

	/**
	 * @return the rarity
	 */
	public IRarity getRarity(RegistryAccess provider) {
		return RarityTagAssociationRegistry.getKeyRarity(this, provider).orElseGet(() -> TreasureRarities.UNKNOWN.get());
	}

	/**
	 * @return the craftable
	 */
	public boolean isCraftable() {
		return craftable;
	}

	/**
	 * @param craftable the craftable to set
	 */
	public KeyItem setCraftable(boolean craftable) {
		this.craftable = craftable;
		return this;
	}

	@Override
	public String toString() {
		return "KeyItem{" +
				"breakable=" + breakable +
				", category=" + category +
				", craftable=" + craftable +
				", durability=" + durability +
				"} " + super.toString();
	}

	/**
	 * @return the category
	 */
	public KeyLockCategory getCategory() {
		return category;
	}

	/**
	 * @param category the category to set
	 */
	public KeyItem setCategory(KeyLockCategory category) {
		this.category = category;
		return this;
	}

	/**
	 * 
	 * @return
	 */
	public boolean isBreakable() {
		return breakable;
	}

	/**
	 * 
	 * @param breakable
	 */
	public KeyItem setBreakable(boolean breakable) {
		this.breakable = breakable;
		return this;
	}

	public KeyItem addFitsLock(BiPredicate<Level, LockItem> p) {
		if (fitsLock == null) {
			fitsLock = new ArrayList<>();
		}
		fitsLock.add(p);
		return this;
	}

	public List<BiPredicate<Level, LockItem>> getFitsLock() {
		return this.fitsLock;
	}

	public KeyItem addBreaksLock(Predicate<LockItem> p) {
		if (breaksLock == null) {
			breaksLock = new ArrayList<>();
		}
		breaksLock.add(p);
		return this;
	}
	
	public List<Predicate<LockItem>> getBreaksLock() {
		return breaksLock;
	}
	
	/**
	 * @return the successProbability
	 */
	public double getSuccessProbability() {
		return successProbability;
	}

	/**
	 * @param successProbability the successProbability to set
	 */
	public KeyItem setSuccessProbability(double successProbability) {
		this.successProbability = successProbability;
		return this;
	}

	/**
	 * Convenience method
	 * @return the damageable
	 */
	public boolean isDamageable(ItemStack stack) {
		// ensure that stack != null -some mod is using mixins on this function
		// and the stack could possibly be null
		if (stack == null) {
			return super.isDamageable(stack);
		}

		IDurabilityHandler handler = stack.getCapability(TreasureCapabilities.DURABILITY).map(h -> h).orElse(null);
		if (handler != null) {
			return !handler.isInfinite();
		}
		return true;
	}

//	public void setDamageable(boolean damageable) {
//		this.damageable = damageable;
//	}


	public int getDurability() {
		return durability;
	}

	public void setDurability(int durability) {
		this.durability = durability;
	}
}
