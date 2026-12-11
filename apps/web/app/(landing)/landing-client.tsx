"use client";

import { useDownloadCta } from "hooks/useDownloadCta";
import { trackEvent } from "@/app/utils/analytics";
import { PhoneDownload } from "@/components/download/PhoneDownload";
import { SectionView } from "@/components/pages/HomeTwo/SectionView";
import { Landing } from "@/components/pages/landing/landing";
import { getDownloadStartedUrl } from "@/lib/download";
import { getDownloadUrl } from "@/utils/platform";
import { SiteDirectory } from "../(site)/Footer";
import { importLoom } from "./import-loom";

const locations = {
	nav: "primary",
	home_header: "primary",
	home_pricing: "free_plan",
	home_final: "secondary",
};

export function LandingClient({
	questions,
	testimonial,
}: Pick<React.ComponentProps<typeof Landing>, "questions" | "testimonial">) {
	const cta = useDownloadCta();
	return (
		<Landing
			questions={questions}
			testimonial={testimonial}
			platform={
				cta.family === "macos"
					? "Mac"
					: cta.family === "windows"
						? "Windows"
						: "Linux"
			}
			download={cta.href}
			windows={getDownloadStartedUrl(getDownloadUrl("windows", false))}
			onDownload={(source) => cta.trackClick(source, locations[source])}
			phoneDownload={
				cta.isPhone
					? (source) => <PhoneDownload className="phone" sourcePage={source} />
					: undefined
			}
			onPlay={() =>
				trackEvent("home_demo_cta_clicked", { source_page: "home_header" })
			}
			onPricing={() =>
				trackEvent("pricing_cta_clicked", {
					source_page: "home_pricing",
					cta_location: "primary",
					target_url: "/pricing",
				})
			}
			onImport={() =>
				trackEvent("loom_import_cta_clicked", {
					source_page: "home_loom_bridge",
					cta_location: "primary",
				})
			}
			importLoom={importLoom}
			moreLinks={<SiteDirectory />}
			section={(name) => <SectionView section={name} />}
		/>
	);
}
