package io.github.rcanbinici.orders.dataimport;

import java.util.List;

import io.github.rcanbinici.orders.dataimport.StagingFile.Column;
import org.springframework.batch.infrastructure.item.ItemProcessor;

/** Passes valid rows through unchanged and throws {@link InvalidRowException} for the others. */
class StagingRowValidator implements ItemProcessor<StagingRow, StagingRow> {

	private final List<Column> columns;

	StagingRowValidator(StagingFile file) {
		this.columns = file.columns();
	}

	@Override
	public StagingRow process(StagingRow row) {
		for (int i = 0; i < columns.size(); i++) {
			check(columns.get(i), row.values().get(i));
		}
		return row;
	}

	private void check(Column column, String value) {
		if (value.isBlank()) {
			if (column.isRequired()) {
				throw new InvalidRowException(column.name() + " is empty");
			}
			// The transform turns only the empty string into NULL.
			if (!value.isEmpty()) {
				throw new InvalidRowException(column.name() + " contains only spaces");
			}
			return;
		}
		if (!column.type().accepts(value)) {
			throw new InvalidRowException(
					"%s is not %s: '%s'".formatted(column.name(), column.type().description(), value));
		}
	}

}
