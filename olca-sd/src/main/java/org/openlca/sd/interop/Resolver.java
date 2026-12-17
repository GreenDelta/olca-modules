package org.openlca.sd.interop;

import org.openlca.commons.Res;
import org.openlca.core.database.IDatabase;
import org.openlca.core.model.ImpactMethod;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.RootEntity;
import org.openlca.sd.model.EntityRef;
import org.openlca.sd.model.LcaSetup;
import org.openlca.sd.model.SdModel;
import org.openlca.sd.model.SystemBinding;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

class Resolver {

	private final LcaSetup lca;
	private final ImpactMethod method;
	private final Map<String, ProductSystem> systems = new HashMap<>();
	private final Map<SystemBinding, List<SystemParam>> params = new HashMap<>();

	private Resolver(LcaSetup lca, ImpactMethod method) {
		this.lca = lca;
		this.method = method;
	}

	static Res<Resolver> of(SdModel model, IDatabase db) {
		var lca = model.lca();

		// resolve the impact method
		ImpactMethod method = null;
		if (lca.impactMethod() != null) {
			var metRes = get(lca.impactMethod(), ImpactMethod.class, db);
			if (metRes.isError()) {
				return metRes.wrapError("Failed to load LCIA method");
			}
			method = metRes.value();
		}

		var resolver = new Resolver(lca, method);
		if (resolver.skipSystems())
			return Res.ok(resolver);

		// resolve system & parameter bindings
		var paramResolver = new ParamResolver(db, lca, method);
		for (var b : lca.systemBindings()) {
			var ref = b.system();
			if (ref == null) continue;
			var sysRes = get(ref, ProductSystem.class, db);
			if (sysRes.isError()) {
				return sysRes.wrapError("Failed to load product system");
			}
			var system = sysRes.value();
			resolver.systems.put(ref.refId(), system);
			resolver.params.put(b, paramResolver.paramsOf(b, system));
		}

		return Res.ok(resolver);
	}

	private static <T extends RootEntity> Res<T> get(
		EntityRef ref, Class<T> type, IDatabase db
	) {
		try {
			T entity = db.get(type, ref.refId());
			return entity != null
				? Res.ok(entity)
				: Res.error("Referenced data set not found in database: " +
				ref.name() + " (" + type.getSimpleName() + ": " + ref.refId() + ")");
		} catch (Exception e) {
			return Res.error("Unexpected error while loading entity", e);
		}
	}

	/// Skips the product system calculations when there is no LCIA method
	/// selected and no LCCs should be calculated. In that case, no other results
	/// are used, and we can completely skip the system calculations.
	boolean skipSystems() {
		return !lca.withCosts()
			&& (method == null || method.impactCategories.isEmpty());
	}

	ImpactMethod impactMethod() {
		return method;
	}

	ProductSystem systemOf(SystemBinding sysLink) {
		return sysLink != null && sysLink.system() != null
			? systems.get(sysLink.system().refId())
			: null;
	}

	/// Returns the parameters that should be applied in the calculations of the
	/// given product system.
	List<SystemParam> paramsOf(SystemBinding sysLink) {
		return params.getOrDefault(sysLink, List.of());
	}
}
