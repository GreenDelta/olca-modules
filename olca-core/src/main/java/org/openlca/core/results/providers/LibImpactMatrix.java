package org.openlca.core.results.providers;

import java.util.Arrays;
import java.util.HashSet;

import org.openlca.core.database.IDatabase;
import org.openlca.core.library.LibMatrix;
import org.openlca.core.library.reader.LibReader;
import org.openlca.core.library.reader.LibReaderRegistry;
import org.openlca.core.matrix.ImpactBuilder;
import org.openlca.core.matrix.format.MatrixBuilder;
import org.openlca.core.matrix.format.MatrixReader;
import org.openlca.core.matrix.index.EnviIndex;
import org.openlca.core.matrix.index.ImpactIndex;
import org.openlca.core.matrix.index.MatrixIndex;

import gnu.trove.list.array.TIntArrayList;

/// Builds the matrix with the characterization factors for LCIA categories
/// from the database and from libraries.
///
/// The factors of library categories are selected in the same way as it is
/// done for categories in the database (see [ImpactBuilder]): in a regionalized
/// calculation, the default factor (the factor without a location) of a flow
/// is used when there is no factor for the specific flow-location pair. In a
/// non-regionalized calculation, only the default factors are used.
///
/// In a library matrix, a missing factor cannot be distinguished from a factor
/// of zero. A zero is always handled as a missing factor, so that the default
/// factor is also used when the regional factor of a library is zero.
public class LibImpactMatrix {

	private final ImpactIndex impactIndex;
	private final EnviIndex flowIndex;

	private LibImpactMatrix(ImpactIndex impacts, EnviIndex flows) {
		this.impactIndex = impacts;
		this.flowIndex = flows;
	}

	public static LibImpactMatrix of(ImpactIndex impacts, EnviIndex flows) {
		return new LibImpactMatrix(impacts, flows);
	}

	public MatrixReader build(IDatabase db, LibReaderRegistry libraries) {
		var builder = new MatrixBuilder();
		builder.ensureSize(impactIndex.size(), flowIndex.size());

		addDatabaseFactors(db, builder);

		var libs = new HashSet<String>();
		for (var impact : impactIndex) {
			if (impact.isFromLibrary() && libs.add(impact.library)) {
				addLibraryFactors(libraries.get(impact.library), builder);
			}
		}

		ImpactBuilder.putVirtualFlowFactors(builder, impactIndex, flowIndex);
		return builder.finish();
	}

	private void addDatabaseFactors(IDatabase db, MatrixBuilder builder) {
		var dbIdx = new ImpactIndex();
		for (var impact : impactIndex) {
			if (!impact.isFromLibrary()) {
				dbIdx.add(impact);
			}
		}
		if (dbIdx.isEmpty())
			return;
		// the flow index is the same, so that only the rows need to be mapped
		ImpactBuilder.of(db, flowIndex)
			.withImpacts(dbIdx)
			.build()
			.impactMatrix
			.iterate((row, col, val) ->
				builder.set(impactIndex.of(dbIdx.at(row)), col, val));
	}

	private void addLibraryFactors(LibReader lib, MatrixBuilder builder) {
		var libImpacts = lib.impactIndex();
		var libFlows = lib.enviIndex();
		if (MatrixIndex.isAbsent(libImpacts) || MatrixIndex.isAbsent(libFlows))
			return;
		var libMatrix = lib.matrixOf(LibMatrix.C);
		if (libMatrix == null)
			return;

		// map the library columns to the columns of the flow index: a regional
		// factor is mapped to the column of its flow-location pair, a default
		// factor to all columns of its flow
		var regionals = new int[libFlows.size()];
		Arrays.fill(regionals, -1);
		var defaults = new TIntArrayList[libFlows.size()];
		flowIndex.each((col, flow) -> {
			int defaultCol = libFlows.of(flow.flow());
			if (defaultCol >= 0) {
				if (defaults[defaultCol] == null) {
					defaults[defaultCol] = new TIntArrayList(1);
				}
				defaults[defaultCol].add(col);
			}
			// flows of a non-regionalized index can still have a location when
			// they were added from a regionalized library
			if (flowIndex.isRegionalized()) {
				int regionalCol = libFlows.of(flow);
				if (regionalCol >= 0 && regionalCol != defaultCol) {
					regionals[regionalCol] = col;
				}
			}
		});

		libMatrix.iterate((libRow, libCol, val) -> {
			if (val == 0)
				return;
			int row = impactIndex.of(libImpacts.at(libRow));
			if (row < 0)
				return;

			// regional factors always overwrite default factors
			int regionalCol = regionals[libCol];
			if (regionalCol >= 0) {
				builder.set(row, regionalCol, val);
				return;
			}

			// default factors are only set when there is no regional factor yet
			var cols = defaults[libCol];
			if (cols == null)
				return;
			for (int i = 0; i < cols.size(); i++) {
				int col = cols.get(i);
				if (builder.get(row, col) == 0) {
					builder.set(row, col, val);
				}
			}
		});
	}
}
