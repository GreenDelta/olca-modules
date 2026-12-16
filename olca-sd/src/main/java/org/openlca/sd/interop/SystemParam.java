package org.openlca.sd.interop;

import org.openlca.core.model.ParameterRedef;
import org.openlca.sd.model.Id;

/// A parameter that is applied in the calculations of a product system.
///
/// @param varId the variable that provides the value of the parameter in each
///              iteration; it is `null` if the parameter has a fixed value
/// @param redef the parameter redefinition; it should be copied before it is
///              modified
record SystemParam(Id varId, ParameterRedef redef) {

	boolean isBound() {
		return varId != null;
	}
}
