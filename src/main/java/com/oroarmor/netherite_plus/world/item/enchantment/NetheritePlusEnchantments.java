/*
 * MIT License
 *
 * Copyright (c) 2021-2026 OroArmor (Eli Orona)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package com.oroarmor.netherite_plus.world.item.enchantment;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.advancements.predicates.ItemPredicate;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.ConditionalEffect;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.effects.EnchantmentValueEffect;
import net.minecraft.world.level.storage.loot.predicates.AllOfCondition;
import net.minecraft.world.level.storage.loot.predicates.AnyOfCondition;
import net.minecraft.world.level.storage.loot.predicates.InvertedLootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.MatchTool;

import net.fabricmc.fabric.api.item.v1.EnchantmentEvents;
import net.fabricmc.fabric.api.item.v1.ResourceSource;

import com.oroarmor.netherite_plus.mixin.CompositeLootItemConditionAccessor;
import com.oroarmor.netherite_plus.mixin.EnchantmentBuilderAccessor;
import com.oroarmor.netherite_plus.world.item.NetheritePlusItems;

public final class NetheritePlusEnchantments {
	public static void init() {
		EnchantmentEvents.MODIFY_WITH_LOOKUP.register(NetheritePlusEnchantments::modifyUnbreaking);
	}

	private static void modifyUnbreaking(ResourceKey<Enchantment> key, Enchantment.Builder builder, ResourceSource source, RegistryOps.RegistryInfoLookup lookup) {
		if (!Enchantments.UNBREAKING.equals(key)) {
			return;
		}

		List<ConditionalEffect<EnchantmentValueEffect>> effects = ((EnchantmentBuilderAccessor) builder).invoke$getEffectsList(EnchantmentEffectComponents.ITEM_DAMAGE);

		if (effects.isEmpty()) {
			return;
		}

		HolderGetter<Item> itemLookup = lookup.lookup(Registries.ITEM).orElse(BuiltInRegistries.ITEM);
		Holder<LootItemCondition> notNetheriteElytra = Holder.direct(
				MatchTool.toolMatches(ItemPredicate.Builder.item().of(itemLookup, NetheritePlusItems.NETHERITE_ELYTRA))
						.invert()
						.build()
		);

		List<ConditionalEffect<EnchantmentValueEffect>> originalEffects = List.copyOf(effects);
		List<Optional<Holder<LootItemCondition>>> updatedRequirements = new ArrayList<>(originalEffects.size());
		boolean modified = false;

		for (ConditionalEffect<EnchantmentValueEffect> effect : originalEffects) {
			if (effect.requirements().isEmpty()) {
				updatedRequirements.add(Optional.empty());
				continue;
			}

			Holder<LootItemCondition> originalRequirement = effect.requirements().get();
			Holder<LootItemCondition> updatedRequirement = excludeNetheriteElytraFromArmorCondition(originalRequirement, notNetheriteElytra);
			updatedRequirements.add(Optional.of(updatedRequirement));

			if (updatedRequirement != originalRequirement) {
				modified = true;
			}
		}

		if (!modified) {
			return;
		}

		effects.clear();

		for (int i = 0; i < originalEffects.size(); i++) {
			ConditionalEffect<EnchantmentValueEffect> originalEffect = originalEffects.get(i);
			Optional<Holder<LootItemCondition>> updatedRequirement = updatedRequirements.get(i);

			if (updatedRequirement.isEmpty() || originalEffect.requirements().isPresent() && updatedRequirement.get() == originalEffect.requirements().get()) {
				effects.add(originalEffect);
			} else {
				Holder<LootItemCondition> requirement = updatedRequirement.get();
				builder.withEffect(EnchantmentEffectComponents.ITEM_DAMAGE, originalEffect.effect(), requirement::value);
			}
		}
	}

	private static Holder<LootItemCondition> excludeNetheriteElytraFromArmorCondition(
			Holder<LootItemCondition> conditionHolder,
			Holder<LootItemCondition> notNetheriteElytra
	) {
		if (!conditionHolder.isBound()) {
			return conditionHolder;
		}

		LootItemCondition condition = conditionHolder.value();

		if (isArmorMatchTool(condition)) {
			return Holder.direct(AllOfCondition.allOf(HolderSet.direct(conditionHolder, notNetheriteElytra)));
		}

		if (condition instanceof InvertedLootItemCondition inverted) {
			Holder<LootItemCondition> updatedTerm = excludeNetheriteElytraFromArmorCondition(inverted.term(), notNetheriteElytra);

			if (updatedTerm != inverted.term()) {
				return Holder.direct(new InvertedLootItemCondition(updatedTerm));
			}

			return conditionHolder;
		}

		if (condition instanceof AllOfCondition || condition instanceof AnyOfCondition) {
			HolderSet<LootItemCondition> terms = ((CompositeLootItemConditionAccessor) condition).getTerms();

			if (terms.unwrapKey().isEmpty() && terms.isBound()) {
				if (condition instanceof AllOfCondition && containsNetheriteElytraExclusion(terms)) {
					return conditionHolder;
				}

				List<Holder<LootItemCondition>> updatedTerms = new ArrayList<>();
				boolean changed = false;

				for (Holder<LootItemCondition> term : terms) {
					Holder<LootItemCondition> updatedTerm = excludeNetheriteElytraFromArmorCondition(term, notNetheriteElytra);
					updatedTerms.add(updatedTerm);

					if (updatedTerm != term) {
						changed = true;
					}
				}

				if (changed) {
					if (condition instanceof AllOfCondition) {
						return Holder.direct(AllOfCondition.allOf(HolderSet.direct(updatedTerms)));
					}

					AnyOfCondition.Builder anyOfBuilder = AnyOfCondition.anyOf();

					for (Holder<LootItemCondition> updatedTerm : updatedTerms) {
						anyOfBuilder.or(updatedTerm);
					}

					return Holder.direct(anyOfBuilder.build());
				}
			}
		}

		return conditionHolder;
	}

	private static boolean isArmorMatchTool(LootItemCondition condition) {
		if (!(condition instanceof MatchTool matchTool) || matchTool.predicate().isEmpty()) {
			return false;
		}

		Optional<HolderSet<Item>> items = matchTool.predicate().get().items();

		if (items.isEmpty()) {
			return false;
		}

		return items.get().unwrapKey()
				.filter(tag -> tag.equals(ItemTags.ARMOR_ENCHANTABLE) || tag.equals(ItemTags.CHEST_ARMOR_ENCHANTABLE))
				.isPresent();
	}

	private static boolean containsNetheriteElytraExclusion(HolderSet<LootItemCondition> terms) {
		for (Holder<LootItemCondition> term : terms) {
			if (term.isBound()
					&& term.value() instanceof InvertedLootItemCondition inverted
					&& inverted.term().isBound()
					&& inverted.term().value() instanceof MatchTool matchTool
					&& matchTool.predicate().isPresent()
					&& matchTool.predicate().get().items().isPresent()) {
				HolderSet<Item> items = matchTool.predicate().get().items().get();

				if (items.unwrapKey().isEmpty() && items.isBound() && items.size() == 1 && items.get(0).value() == NetheritePlusItems.NETHERITE_ELYTRA) {
					return true;
				}
			}
		}

		return false;
	}
}
