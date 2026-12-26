package com.paintworld.client;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.paintworld.EffectPayload;
import com.paintworld.PaintPayload;
import com.paintworld.PaintWorld;
import com.paintworld.PointsPayload;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.item.ItemStack;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.BlockPos;

public class PaintWorldClient implements ClientModInitializer {
	public static final Set<Long> PAINTED = ConcurrentHashMap.newKeySet();
	public static volatile boolean all;

	/** A running snap: blocks inside the radius already show the new state. */
	private record Wave(int x, int z, double radius, boolean toColor) {}

	private static volatile Wave wave;
	private static int flash;
	private static final int FLASH = 25;
	private static final double WAVE_SPEED = 1.5; // blocks per tick

	private static int points;
	private static int ticks;
	/** Changed area of each 16x16x16 section, waiting to be redrawn: min x y z, max x y z. */
	private static final Map<Long, int[]> DIRTY = new HashMap<>();

	private static void markDirty(BlockPos p) {
		long key = BlockPos.asLong(p.getX() >> 4, p.getY() >> 4, p.getZ() >> 4);
		int[] box = DIRTY.get(key);
		if (box == null) {
			DIRTY.put(key, new int[] {p.getX(), p.getY(), p.getZ(), p.getX(), p.getY(), p.getZ()});
			return;
		}
		box[0] = Math.min(box[0], p.getX());
		box[1] = Math.min(box[1], p.getY());
		box[2] = Math.min(box[2], p.getZ());
		box[3] = Math.max(box[3], p.getX());
		box[4] = Math.max(box[4], p.getY());
		box[5] = Math.max(box[5], p.getZ());
	}

	// redraw in batches, so a section painted many times in a row is rebuilt once
	private static void flush(Minecraft client) {
		if (++ticks % 3 != 0 || DIRTY.isEmpty() || client.level == null) return;
		for (int[] b : DIRTY.values()) {
			client.levelRenderer.setBlocksDirty(b[0], b[1], b[2], b[3], b[4], b[5]);
		}
		DIRTY.clear();
	}

	public static boolean colored(BlockPos pos) {
		Wave w = wave;
		if (w != null) {
			double dx = pos.getX() - w.x(), dz = pos.getZ() - w.z();
			if (dx * dx + dz * dz <= w.radius() * w.radius()) return w.toColor();
		}
		return all || PAINTED.contains(pos.asLong());
	}

	private static void tick(Minecraft client) {
		flush(client);
		if (flash > 0) flash--;
		Wave w = wave;
		if (w == null || client.level == null) return;
		double radius = w.radius() + WAVE_SPEED;
		wave = new Wave(w.x(), w.z(), radius, w.toColor());
		if (client.level.getGameTime() % 8 != 0) return;
		double limit = client.options.getEffectiveRenderDistance() * 16 + 32;
		if (radius > limit) {
			all = w.toColor();
			if (!all) PAINTED.clear();
			wave = null;
			client.levelRenderer.allChanged();
			return;
		}
		// redraw only the chunk columns near the edge of the wave
		int n = (int) (radius / 16) + 1;
		for (int cx = -n; cx <= n; cx++) {
			for (int cz = -n; cz <= n; cz++) {
				int x = ((w.x() >> 4) + cx) * 16, z = ((w.z() >> 4) + cz) * 16;
				double d = Math.hypot(x + 8 - w.x(), z + 8 - w.z());
				// only columns the edge has crossed since the last redraw (12 blocks ago)
				if (d < radius - 24 || d > radius + 12) continue;
				client.levelRenderer.setBlocksDirty(x, client.level.getMinY(), z, x + 15, client.level.getMaxY(), z + 15);
			}
		}
	}

	@Override
	public void onInitializeClient() {
		ModelLoadingPlugin.register(plugin -> plugin.modifyBlockModelAfterBake()
				.register((model, context) -> new GrayModel(model)));

		ClientTickEvents.END_CLIENT_TICK.register(PaintWorldClient::tick);
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("paintworld", "flash"), (graphics, delta) -> {
			if (flash > 0) {
				int alpha = 230 * flash / FLASH;
				graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), (alpha << 24) | 0xFFFFFF);
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(EffectPayload.TYPE, (payload, context) -> {
			flash = FLASH;
			if (payload.wave()) {
				BlockPos p = BlockPos.of(payload.center());
				// start from the opposite state so the change spreads from the player
				all = !payload.toColor();
				wave = new Wave(p.getX(), p.getZ(), 0, payload.toColor());
			}
		});

		ClientPlayNetworking.registerGlobalReceiver(PaintPayload.TYPE, (payload, context) -> {
			if (payload.reset()) {
				PAINTED.clear();
				wave = null;
				all = payload.all();
				PAINTED.addAll(payload.positions());
				DIRTY.clear();
				context.client().levelRenderer.allChanged();
				return;
			}
			for (long value : payload.positions()) {
				PAINTED.add(value);
				markDirty(BlockPos.of(value));
			}
		});

		ClientPlayNetworking.registerGlobalReceiver(PointsPayload.TYPE, (payload, context) -> points = payload.points());

		// watermark in the bottom-right corner
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("paintworld", "watermark"), (graphics, delta) -> {
			Minecraft client = Minecraft.getInstance();
			String text = "AR Gaming";
			graphics.drawString(client.font, text, graphics.guiWidth() - client.font.width(text) - 6,
					graphics.guiHeight() - 14, 0xB0FFFFFF, true);
		});

		// points box in the top-left corner
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("paintworld", "points"), (graphics, delta) -> {
			Minecraft client = Minecraft.getInstance();
			String text = points + (points == 1 ? " point" : " points");
			int width = client.font.width(text) + 30;
			graphics.fill(4, 4, 4 + width, 26, 0xB0000000);
			graphics.fill(4, 4, 6, 26, 0xFFFF5FB0);
			graphics.renderItem(new ItemStack(PaintWorld.brush), 8, 7);
			graphics.drawString(client.font, text, 28, 11, 0xFFFFFFFF, true);
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			PAINTED.clear();
			all = false;
			wave = null;
			flash = 0;
			points = 0;
			DIRTY.clear();
		});
	}
}
