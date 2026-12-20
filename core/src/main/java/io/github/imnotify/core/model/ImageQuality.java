package io.github.imnotify.core.model;

/**
 * Allowed image quality tiers of the shared layer. There is deliberately no ORIGINAL tier:
 * providers may only return thumbnails or the normal compressed image.
 */
public enum ImageQuality {
	UNKNOWN(0),
	THUMBNAIL(1),
	HD_THUMBNAIL(2),
	/** The normal compressed image served for in-chat display. Never the original file. */
	NORMAL_COMPRESSED(3);

	public final int rank;

	ImageQuality(int rank) {
		this.rank = rank;
	}

	public static ImageQuality fromLegacyRank(int rank) {
		if (rank >= NORMAL_COMPRESSED.rank) return NORMAL_COMPRESSED;
		if (rank == HD_THUMBNAIL.rank) return HD_THUMBNAIL;
		if (rank == THUMBNAIL.rank) return THUMBNAIL;
		return UNKNOWN;
	}
}
