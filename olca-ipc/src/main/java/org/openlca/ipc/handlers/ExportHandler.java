package org.openlca.ipc.handlers;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.openlca.core.database.Daos;
import org.openlca.core.model.ModelType;
import org.openlca.ipc.Responses;
import org.openlca.ipc.Rpc;
import org.openlca.ipc.RpcRequest;
import org.openlca.ipc.RpcResponse;
import org.openlca.jsonld.Json;
import org.openlca.jsonld.LibraryLink;
import org.openlca.jsonld.ZipStore;
import org.openlca.jsonld.output.JsonExport;

import com.google.gson.JsonObject;

public class ExportHandler {

	private final HandlerContext context;

	public ExportHandler(HandlerContext context) {
		this.context = context;
	}

	@Rpc(value = "export/json-ld", writes = true)
	public RpcResponse jsonLd(RpcRequest req) {
		if (req == null || req.params == null || !req.params.isJsonObject())
			return Responses.badRequest("the parameters must be an object", req);
		var obj = req.params.getAsJsonObject();
		var path = Json.getString(obj, "path");
		if (path == null)
			return Responses.badRequest("No `path` given", req);
		var models = getModels(obj);
		if (models.isEmpty())
			return Responses.badRequest("No `models` given", req);

		var missing = new ArrayList<String>();
		try (var store = ZipStore.open(new File(path))) {
			store.putLibraryLinks(LibraryLink.of(context.db().getLibraries()));
			var export = new JsonExport(context.db(), store);
			for (var type : models.keySet()) {
				var dao = Daos.root(context.db(), type);
				for (var refId : models.get(type)) {
					var entity = dao.getForRefId(refId);
					if (entity == null) {
						missing.add(refId);
					} else {
						export.write(entity);
					}
				}
			}
		} catch (Exception e) {
			return Responses.serverError(e, req);
		}
		var message = "Exported to " + path;
		return missing.isEmpty()
			? Responses.ok(message, req)
			: Responses.ok(message + "; models not found: "
				+ String.join(", ", missing), req);
	}

	private Map<ModelType, Set<String>> getModels(JsonObject obj) {
		var map = new HashMap<ModelType, Set<String>>();
		Json.forEachObject(obj, "models", model -> {
			String id = Json.getString(model, "@id");
			String type = Json.getString(model, "@type");
			if (id == null || type == null)
				return;
			for (ModelType t : ModelType.values()) {
				var clazz = t.getModelClass();
				if (clazz != null && clazz.getSimpleName().equals(type)) {
					var ids = map.computeIfAbsent(t, _ -> new HashSet<>());
					ids.add(id);
				}
			}
		});
		return map;
	}

}
