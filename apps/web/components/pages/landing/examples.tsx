import {
	ArrowRight,
	Cloud,
	FileSpreadsheet,
	HardDrive,
	Link2,
	Server,
} from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Artwork } from "./bloom";

export function useExample() {
	const ref = useRef<HTMLDivElement>(null);
	const [entered, setEntered] = useState(false);
	useEffect(() => {
		const node = ref.current;
		if (!node) return;
		const observer = new IntersectionObserver(
			([entry]) => {
				if (entry?.isIntersecting && entry.intersectionRatio >= 0.55) {
					observer.disconnect();
					setEntered(true);
				}
			},
			{ threshold: 0.55 },
		);
		observer.observe(node);
		return () => observer.disconnect();
	}, []);
	return { ref, "data-entered": entered };
}

const destinations = [
	{
		label: "This computer",
		icon: HardDrive,
		detail:
			"Studio saves the full recording on your computer. Edit it and export a file without uploading it.",
		href: "/features/studio-mode",
		guide: "Explore Studio Mode",
		path: "M300 0V30Q300 50 280 50H120Q100 50 100 70V109",
	},
	{
		label: "Cloud",
		icon: Cloud,
		detail:
			"Share a link through Cap Cloud. On Pro, you can connect your own S3-compatible bucket instead.",
		href: "/docs/s3-config",
		guide: "Connect a bucket",
		path: "M300 0V109",
	},
	{
		label: "Your server",
		icon: Server,
		detail:
			"Run Cap on your own infrastructure with Docker. You manage the instance, the database and where the files live.",
		href: "/self-hosting",
		guide: "Self-hosting guide",
		path: "M300 0V30Q300 50 320 50H480Q500 50 500 70V109",
	},
] as const;

export function Storage() {
	const [chosen, setSelection] = useState<(typeof destinations)[number]>(
		destinations[0],
	);
	const example = useExample();
	return (
		<section className="wrap storage">
			<h2>Where does the recording go?</h2>
			<div className="routing" {...example}>
				<div className="source-clip" aria-hidden="true">
					<Artwork time={11.8} reduced />
					<span>
						Bloom <small>0:12</small>
					</span>
				</div>
				<svg
					className="branches"
					viewBox="0 0 600 110"
					fill="none"
					aria-hidden="true"
				>
					{destinations.map(({ path }) => (
						<path key={path} stroke="var(--border)" strokeWidth="2" d={path} />
					))}
					<g key={chosen.label}>
						<path
							className="route"
							stroke="#4785ff"
							strokeWidth="2"
							d={chosen.path}
							pathLength="1"
						/>
						<g
							className="parcel"
							style={{ offsetPath: `path("${chosen.path}")` }}
						>
							<rect
								x="-29"
								y="-17"
								width="58"
								height="34"
								fill="#0b2365"
								rx="5"
								stroke="#adc9ff"
								strokeWidth="2"
							/>
							<image
								href="/landing/Bloom.svg"
								x="-27"
								y="-16"
								width="32"
								height="32"
							/>
							<path d="M9 -6L18 0L9 6Z" fill="white" />
						</g>
					</g>
				</svg>
				<div className="destinations">
					{destinations.map((destination) => {
						const Icon = destination.icon;
						return (
							<button
								type="button"
								key={destination.label}
								aria-pressed={destination === chosen}
								onClick={() => setSelection(destination)}
							>
								<Icon />
								{destination.label}
							</button>
						);
					})}
				</div>
			</div>
			<div className="storage-detail" aria-live="polite">
				<p key={chosen.label}>{chosen.detail}</p>
				<a className="guide" href={chosen.href}>
					{chosen.guide}
					<ArrowRight />
				</a>
			</div>
		</section>
	);
}

export function LibraryExample({ bulk }: { bulk: boolean }) {
	const example = useExample();
	return (
		<div className="library" {...example}>
			<div key={bulk ? "csv" : "link"} className="transfer">
				<div className="library-origin">
					{bulk ? <FileSpreadsheet size={18} /> : <Link2 size={18} />}
					{bulk ? "Loom library.csv" : "loom.com/share/…"}
				</div>
				<div className="library-item">
					<div aria-hidden="true">
						<Artwork reduced time={5.3} format="modes" />
						<span>0:12</span>
					</div>
					<strong>Bloom</strong>
					<span>My Caps</span>
				</div>
			</div>
			<span>Example import</span>
		</div>
	);
}

export function LastFrame() {
	const example = useExample();
	return (
		<div className="last-frame" {...example} aria-hidden="true">
			<Artwork time={4} reduced format="modes" />
			<div>
				<span>0:04</span>
			</div>
		</div>
	);
}
