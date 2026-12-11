import "../(site)/tailwind-base.css";
import { Instrument_Serif } from "next/font/google";
import { DiscordLinkPreview } from "@/components/pages/HomeTwo/DiscordLinkPreview";
import { htGeist, htSans } from "@/components/pages/HomeTwo/fonts";
import { homePageMetadata } from "@/components/pages/HomeTwo/metadata";
import { HomeTwoSchema } from "@/components/pages/HomeTwo/Schema";
import { homepageCopy } from "@/data/homepage-copy";
import { testimonials } from "@/data/testimonials";
import { SiteServices } from "../Layout/SiteServices";
import { LandingClient } from "./landing-client";

const bloom = Instrument_Serif({
	subsets: ["latin"],
	weight: "400",
	variable: "--font-bloom",
	display: "swap",
});

export const metadata = homePageMetadata;

export default function Home() {
	return (
		<div className={`${htSans.variable} ${htGeist.variable} ${bloom.variable}`}>
			<HomeTwoSchema />
			<DiscordLinkPreview />
			<LandingClient
				questions={homepageCopy.faq.items}
				testimonial={testimonials.find(({ handle }) => handle === "@Greg__LD")}
			/>
			<SiteServices />
		</div>
	);
}
