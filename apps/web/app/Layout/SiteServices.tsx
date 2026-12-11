import { buildEnv } from "@cap/env";
import { DubAnalytics } from "@/components/referrals/DubAnalytics";
import { DeferredMessengerWidget } from "./DeferredMessengerWidget";

export function SiteServices() {
	if (buildEnv.NEXT_PUBLIC_IS_CAP !== "true") return null;
	return (
		<>
			<DeferredMessengerWidget />
			<DubAnalytics />
		</>
	);
}
