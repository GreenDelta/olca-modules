package org.openlca.sd.interop;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import org.openlca.commons.Strings;
import org.openlca.core.database.IDatabase;
import org.openlca.core.database.NativeSql;
import org.openlca.core.model.ImpactMethod;
import org.openlca.core.model.ParameterRedef;
import org.openlca.core.model.ProductSystem;
import org.openlca.sd.model.LcaSetup;
import org.openlca.sd.model.SystemBinding;
import org.openlca.sd.model.VarBinding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Resolves the parameters that are applied in the calculations of a product
/// system. The more specific definition of a parameter wins, in this order:
///
/// 1. the bindings of the product system
/// 2. the bindings of the general setup
/// 3. the baseline parameter set of the product system
///
/// Each parameter is contained only once in the result, because it depends on
/// the calculation (with or without sub-systems) if the first or last definition
/// of a parameter would be used.
///
/// Parameters with a context that is not part of the calculation (e.g. of an
/// impact category of another LCIA method) are skipped. They have no effect but
/// would otherwise overwrite a global parameter with the same name.
class ParamResolver {

	private final Logger log = LoggerFactory.getLogger(getClass());
	private final IDatabase db;
	private final Set<Key> bindable;
	private final Set<Long> impacts = new HashSet<>();
	private final List<SystemParam> setupParams;

	ParamResolver(IDatabase db, LcaSetup lca, ImpactMethod method) {
		this.db = db;
		this.bindable = bindableOf(lca);
		if (method != null) {
			for (var impact : method.impactCategories) {
				impacts.add(impact.id);
			}
		}
		this.setupParams = resolve(lca.paramBindings(), impacts);
	}

	List<SystemParam> paramsOf(SystemBinding binding, ProductSystem system) {
		var contexts = new HashSet<>(impacts);
		contexts.addAll(system.processes);

		var params = new LinkedHashMap<Key, SystemParam>();
		for (var redef : baselineOf(system)) {
			if (redef.contextId == null || contexts.contains(redef.contextId)) {
				params.put(Key.of(redef), new SystemParam(null, redef));
			}
		}
		for (var param : setupParams) {
			params.put(Key.of(param.redef()), param);
		}
		for (var param : resolve(binding.varBindings(), contexts)) {
			params.put(Key.of(param.redef()), param);
		}
		return List.copyOf(params.values());
	}

	private List<ParameterRedef> baselineOf(ProductSystem system) {
		var sets = system.parameterSets;
		if (sets.isEmpty())
			return List.of();
		return sets.stream()
			.filter(set -> set.isBaseline)
			.findFirst()
			.orElse(sets.getFirst())
			.parameters;
	}

	private List<SystemParam> resolve(
		List<VarBinding> bindings, Set<Long> contexts
	) {
		var params = new ArrayList<SystemParam>();
		for (var b : bindings) {
			if (b.varId() == null || Strings.isBlank(b.parameter())) {
				log.warn("skipped incomplete parameter binding: {}", b);
				continue;
			}

			var redef = new ParameterRedef();
			redef.name = b.parameter().strip();
			if (b.context() != null && !putContext(b, redef, contexts)) {
				log.warn("skipped parameter binding, its context is not part of"
					+ " the calculation: {}", b);
				continue;
			}
			if (!bindable.contains(Key.of(redef))) {
				log.warn("skipped parameter binding, the parameter does not"
					+ " exist: {}", b);
				continue;
			}
			params.add(new SystemParam(b.varId(), redef));
		}
		return params;
	}

	private boolean putContext(
		VarBinding binding, ParameterRedef redef, Set<Long> contexts
	) {
		var ref = binding.context();
		if (ref.type() == null || ref.refId() == null)
			return false;
		var d = db.getDescriptor(ref.type().getModelClass(), ref.refId());
		if (d == null || !contexts.contains(d.id))
			return false;
		redef.contextId = d.id;
		redef.contextType = ref.type();
		return true;
	}

	/// Returns the keys of the existing parameters in the database that have the
	/// name of a bound parameter.
	private Set<Key> bindableOf(LcaSetup lca) {
		var names = new HashSet<String>();
		for (var bindings : lca.allParamBindings()) {
			for (var b : bindings) {
				names.add(Key.normalize(b.parameter()));
			}
		}
		if (names.isEmpty())
			return Set.of();

		var keys = new HashSet<Key>();
		var sql = "select name, f_owner from tbl_parameters";
		NativeSql.on(db).query(sql, r -> {
			var name = Key.normalize(r.getString(1));
			if (names.contains(name)) {
				keys.add(new Key(name, r.getLong(2)));
			}
			return true;
		});
		return keys;
	}

	/// Identifies a parameter. The context is `0` for global parameters.
	private record Key(String name, long context) {

		static Key of(ParameterRedef redef) {
			return new Key(
				normalize(redef.name),
				redef.contextId != null ? redef.contextId : 0L);
		}

		static String normalize(String name) {
			return name != null ? name.strip().toLowerCase() : "";
		}
	}
}
