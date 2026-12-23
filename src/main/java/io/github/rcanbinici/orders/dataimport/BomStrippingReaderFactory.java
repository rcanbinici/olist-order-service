package io.github.rcanbinici.orders.dataimport;

import java.io.BufferedReader;
import java.io.IOException;

import org.springframework.batch.infrastructure.item.file.BufferedReaderFactory;
import org.springframework.batch.infrastructure.item.file.DefaultBufferedReaderFactory;
import org.springframework.core.io.Resource;

/** Drops a leading byte order mark, which Java's UTF-8 decoder would otherwise keep as part of the first field. */
class BomStrippingReaderFactory implements BufferedReaderFactory {

	private static final char BYTE_ORDER_MARK = '\uFEFF';

	private final BufferedReaderFactory delegate = new DefaultBufferedReaderFactory();

	@Override
	public BufferedReader create(Resource resource, String encoding) throws IOException {
		BufferedReader reader = delegate.create(resource, encoding);
		reader.mark(1);
		if (reader.read() != BYTE_ORDER_MARK) {
			reader.reset();
		}
		return reader;
	}

}
