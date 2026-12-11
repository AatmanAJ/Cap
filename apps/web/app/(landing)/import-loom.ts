"use server";

import { getCurrentUser } from "@cap/database/auth/session";
import { redirect } from "next/navigation";
import { buildLoomImportHref, isLoomShareUrl } from "@/lib/loom-import-href";

export async function importLoom(data: FormData) {
	const mode = data.get("mode") === "csv" ? "csv" : "single";
	const input = data.get("url");
	const loomUrl = typeof input === "string" ? input.trim() : "";
	if (mode === "single" && !isLoomShareUrl(loomUrl))
		redirect("/migrate-from-loom");
	redirect(
		buildLoomImportHref({
			signedIn: Boolean(await getCurrentUser()),
			mode,
			loomUrl: mode === "single" ? loomUrl : undefined,
		}),
	);
}
