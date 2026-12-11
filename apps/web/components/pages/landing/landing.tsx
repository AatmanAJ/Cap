import { ArrowUpRight, Check, Download, Menu } from "lucide-react";
import { type ReactNode, useEffect, useRef, useState } from "react";
import { PRICING } from "../../../data/pricing";
import { isLoomShareUrl } from "../../../lib/loom-import-href";
import { Editor, Modes, Share } from "./recording";
import "./landing.css";
import "./recording.css";
import "./pricing.css";

const github = "https://github.com/CapSoftware/Cap";
const directory = {
	Product: {
		"Studio Mode": "/features/studio-mode",
		"Instant Mode": "/features/instant-mode",
		"Share pages": "#share",
		Pricing: "/pricing",
	},
	Resources: {
		Documentation: "/docs",
		"Self-hosting": "/self-hosting",
		GitHub: github,
		"Import from Loom": "/migrate-from-loom",
	},
	Company: {
		About: "/about",
		Blog: "/blog",
		Privacy: "/privacy",
		Terms: "/terms",
	},
};

type Source = "nav" | "home_header" | "home_pricing" | "home_final";
type Props = {
	platform: "Mac" | "Windows" | "Linux";
	download: string;
	windows: string;
	phoneDownload?: (source: Source) => ReactNode;
	onDownload: (source: Source) => void;
	onPlay: () => void;
	onPricing: () => void;
	onImport: () => void;
	importLoom: (data: FormData) => Promise<void>;
	questions: readonly { question: string; answer: string }[];
	testimonial: { handle: string; content: string; url: string } | undefined;
	moreLinks?: ReactNode;
	section?: (name: string) => ReactNode;
};

function Brand() {
	return (
		<a className="brand" href="/home">
			<span>Cap home</span>
		</a>
	);
}

function Header({ download, onDownload }: Props) {
	const details = useRef<HTMLDetailsElement>(null);
	useEffect(() => {
		function dismiss(event: Event) {
			if (
				details.current &&
				event.target instanceof Node &&
				!details.current.contains(event.target)
			)
				details.current.open = false;
		}
		document.addEventListener("pointerdown", dismiss);
		document.addEventListener("focusin", dismiss);
		return () => {
			document.removeEventListener("pointerdown", dismiss);
			document.removeEventListener("focusin", dismiss);
		};
	}, []);
	return (
		<header className="wrap row">
			<Brand />
			<nav aria-label="Main">
				<details
					ref={details}
					onKeyDown={(event) => {
						if (event.key === "Escape") {
							event.currentTarget.open = false;
							event.currentTarget.querySelector("summary")?.focus();
						}
					}}
				>
					<summary>
						Product
						<Menu size={22} />
					</summary>
					<div className="menu">
						{Object.entries({
							"Instant and Studio": "#modes",
							"Share pages": "#share",
							"All features": "/features",
							"Download App": "/download",
							"Import from Loom": "/migrate-from-loom",
							"Self-host Cap": "/self-hosting",
							"Join the community": "https://cap.link/discord",
							"Free tools": "/tools",
							"Cap for Agents": "/agents",
							"Cap Infra": "/infra",
							Testimonials: "/testimonials",
							Support: "/support",
							FAQs: "/faq",
							Changelog: "/changelog",
							About: "/about",
							Blog: "/blog",
							Pricing: "/pricing",
							"Open source": github,
							Docs: "/docs",
							"Sign up": "/signup",
						}).map(([label, href]) => (
							<a
								key={label}
								href={href}
								onClick={() => {
									if (details.current) details.current.open = false;
								}}
							>
								{label}
							</a>
						))}
					</div>
				</details>
				<a href="#pricing">Pricing</a>
				<a href={github}>Open source</a>
				<a href="/docs">Docs</a>
			</nav>
			<div className="actions">
				<a href="/login">Sign in</a>
				<a className="solid" href={download} onClick={() => onDownload("nav")}>
					Download
				</a>
			</div>
		</header>
	);
}

function Downloads({
	page,
	source,
}: {
	page: Props;
	source: "home_header" | "home_final";
}) {
	if (page.phoneDownload) return page.phoneDownload(source);
	const mac = page.platform === "Mac";
	return (
		<div className="actions">
			<a
				className="primary"
				href={page.download}
				onClick={() => page.onDownload(source)}
			>
				<Download size={18} />
				Download for {page.platform}
			</a>
			<a className="other" href={mac ? page.windows : "/download"}>
				{mac ? "Windows" : "All platforms"}
			</a>
		</div>
	);
}

function Storage() {
	return (
		<section className="band">
			<div className="wrap columns storage">
				<div>
					<h2>
						Where do your
						<br /> recordings live?
					</h2>
					<p>
						Cap is open source. Read the source on GitHub, including how
						recordings are stored.
					</p>
					<div className="actions">
						<a className="guide" href={github}>
							View on GitHub <ArrowUpRight />
						</a>
						<a className="guide" href="/self-hosting">
							Self-hosting guide <ArrowUpRight />
						</a>
					</div>
				</div>
				<div className="answers">
					<div>
						<h3>Local recording</h3>
						<p>
							Studio Mode saves the full-quality recording on your computer.
						</p>
					</div>
					<div>
						<h3>Cap Cloud or your bucket</h3>
						<p>
							Keep shared recordings on Cap’s cloud or use S3-compatible
							storage.
						</p>
					</div>
					<div>
						<h3>Your own server</h3>
						<p>
							Run Cap yourself with Docker. The self-hosting guide covers setup.
						</p>
					</div>
				</div>
			</div>
		</section>
	);
}

function Migration({ importLoom, onImport }: Props) {
	const [bulk, setBulk] = useState(false);
	const [url, setUrl] = useState("");
	const [pending, setPending] = useState(false);
	return (
		<section className="wrap columns migration">
			<div className="importer">
				<form
					action={async (data) => {
						setPending(true);
						onImport();
						try {
							await importLoom(data);
						} finally {
							setPending(false);
						}
					}}
				>
					<div>
						<button
							type="button"
							aria-pressed={!bulk}
							onClick={() => setBulk(false)}
						>
							Single Video
						</button>
						<button
							type="button"
							aria-pressed={bulk}
							onClick={() => setBulk(true)}
						>
							Bulk Import
						</button>
					</div>
					{bulk ? (
						<p>
							Continue to Cap to upload a CSV of your Loom library.
							<input type="hidden" name="mode" value="csv" />
						</p>
					) : (
						<label>
							Loom video URL
							<input
								type="url"
								name="url"
								value={url}
								required
								placeholder="https://www.loom.com/share/…"
								onChange={(event) => {
									const value = event.currentTarget.value;
									setUrl(value);
									event.currentTarget.setCustomValidity(
										!value || isLoomShareUrl(value)
											? ""
											: "Enter a Loom share or embed link.",
									);
								}}
							/>
						</label>
					)}
					<div className="row">
						<span>Import to My Caps</span>
						<button className="solid" disabled={pending} type="submit">
							{bulk ? "Continue to Cap" : "Import Loom"}
						</button>
					</div>
				</form>
			</div>
			<div>
				<h2>Moving from Loom?</h2>
				<p>
					Bring a recording across with its Loom link, or import your library
					from a CSV file. You can keep the videos you already made.
				</p>
				<a className="guide" href="/migrate-from-loom" onClick={onImport}>
					Import from Loom <ArrowUpRight />
				</a>
			</div>
		</section>
	);
}

function Proof({ testimonial }: Props) {
	return (
		<section className="wrap proof" aria-label="Customers">
			<div className="logos">
				{["Tesla", "Microsoft", "Coinbase", "Dropbox", "IBM", "Berkeley"].map(
					(name) => (
						<span
							key={name}
							role="img"
							aria-label={name}
							style={{ maskImage: `url(/logos/${name.toLowerCase()}.svg)` }}
						/>
					),
				)}
			</div>
			{testimonial && (
				<figure>
					<blockquote>“{testimonial.content}”</blockquote>
					<figcaption>
						<a href={testimonial.url}>{testimonial.handle}</a>
					</figcaption>
				</figure>
			)}
		</section>
	);
}

function PlanMark({ plan }: { plan: "Personal" | "Desktop" | "Cap Pro" }) {
	return (
		<svg
			aria-hidden="true"
			className="plan-mark"
			viewBox="0 0 80 60"
			fill="none"
			stroke="currentColor"
			strokeWidth="1.8"
			strokeLinejoin="round"
			strokeLinecap="round"
		>
			{plan === "Personal" && (
				<>
					<path d="M5 12H59V48H5Z" fill="currentColor" fillOpacity=".08" />
					<path
						d="M2 9H8V15H2Z M56 9H62V15H56Z M2 45H8V51H2Z M56 45H62V51H56Z"
						fill="var(--paper)"
					/>
					<path d="M27 23L39 30L27 37Z" fill="currentColor" />
					<path
						className="foreground"
						d="M48 33L71 42L61 45L57 56Z"
						fill="var(--paper)"
					/>
				</>
			)}
			{plan === "Desktop" && (
				<>
					<rect
						x="3"
						y="7"
						width="52"
						height="35"
						rx="5"
						fill="currentColor"
						fillOpacity=".08"
					/>
					<path d="M3 15H55M9 11H10M14 11H15" />
					<g className="foreground">
						<rect
							x="14"
							y="19"
							width="52"
							height="35"
							rx="5"
							fill="var(--paper)"
						/>
						<path d="M20 43H60M30 39V49" opacity=".55" />
						<path d="M22 29h15m5 0h13m-33 5h7m5 0h17" strokeWidth="3" />
						<circle cx="62" cy="18" r="11" fill="currentColor" />
						<path
							d="M57 18l3.5 3.5 6-7"
							stroke="var(--paper)"
							strokeWidth="2.5"
						/>
					</g>
				</>
			)}
			{plan === "Cap Pro" && (
				<>
					<rect
						x="3"
						y="15"
						width="51"
						height="35"
						rx="6"
						fill="currentColor"
						fillOpacity=".08"
					/>
					<path d="M9 43h39" opacity=".55" />
					<path d="M26 25L35 30L26 35Z" fill="currentColor" />
					<circle cx="21" cy="43" r="2.5" fill="currentColor" />
					<g className="foreground">
						<path
							d="M45 6H66Q74 6 74 14V21Q74 29 66 29H54L45 36V29Q37 29 37 21V14Q37 6 45 6Z"
							fill="currentColor"
						/>
						<path
							d="M46 17.5H47M55 17.5H56M64 17.5H65"
							stroke="var(--paper)"
							strokeWidth="3"
						/>
					</g>
				</>
			)}
		</svg>
	);
}

function Period({
	name,
	options,
	alternate,
	onChange,
}: {
	name: string;
	options: [string, string];
	alternate: boolean;
	onChange: (alternate: boolean) => void;
}) {
	return (
		<fieldset className="period" aria-label={name} data-alternate={alternate}>
			{options.map((option, index) => (
				<button
					key={option}
					type="button"
					aria-pressed={alternate === (index === 1)}
					onClick={() => onChange(index === 1)}
				>
					{option}
				</button>
			))}
		</fieldset>
	);
}

function Pricing({ onPricing, download, onDownload }: Props) {
	const [monthly, setMonthly] = useState(false);
	const [lifetime, setLifetime] = useState(false);
	const { commercial, pro } = PRICING;
	const plans = [
		{
			title: "Personal",
			description: "Record and edit for yourself.",
			price: "Free",
			cadence: "",
			detail: "No subscription needed",
			action: "Download Cap",
			href: download,
			click: () => onDownload("home_pricing"),
			features: [
				"Unlimited local recordings",
				"Full Studio editor and 4K export",
				"25 links a month, up to 5 minutes each",
			],
		},
		{
			title: "Desktop",
			description: "Use Cap for commercial work.",
			price: `$${lifetime ? commercial.lifetime : commercial.yearly}`,
			cadence: lifetime ? "once" : "a year",
			detail: lifetime
				? "One licence, no renewal"
				: "Per licence, renewed yearly",
			switcher: (
				<Period
					name="Desktop licence"
					options={["Yearly", "Lifetime"]}
					alternate={lifetime}
					onChange={setLifetime}
				/>
			),
			action: "Get a licence",
			href: "/pricing#plans",
			features: [
				"Everything in Personal",
				"Commercial rights for one person",
				"25 links a month, up to 5 minutes each",
			],
		},
		{
			title: "Cap Pro",
			description: "Share longer videos with your team.",
			price: `$${monthly ? pro.monthly : pro.annualPerMonth}`,
			cadence: "a month",
			detail: monthly
				? "Per user, billed monthly"
				: `Per user, $${pro.yearlyTotal} billed yearly`,
			switcher: (
				<Period
					name="Cap Pro billing"
					options={["Yearly", "Monthly"]}
					alternate={monthly}
					onChange={setMonthly}
				/>
			),
			action: "Get Cap Pro",
			href: "/pricing#plans",
			click: onPricing,
			features: [
				"Everything in Desktop",
				"Unlimited cloud sharing and storage",
				"AI summaries and viewer analytics",
			],
		},
	] as const;
	return (
		<section className="wrap pricing" id={"pricing"}>
			<h2>How much does Cap cost?</h2>
			<div className="plans">
				{plans.map((plan) => (
					<article key={plan.title}>
						<div className="row">
							<PlanMark plan={plan.title} />
							{"switcher" in plan && plan.switcher}
						</div>
						<h3>{plan.title}</h3>
						<p>{plan.description}</p>
						<div aria-live="polite" aria-atomic="true" className="amount">
							<strong key={plan.price}>{plan.price}</strong> {plan.cadence}
							<p>{plan.detail}</p>
						</div>
						<a
							className={plan.title === "Cap Pro" ? "primary" : undefined}
							href={plan.href}
							onClick={"click" in plan ? plan.click : undefined}
						>
							{plan.action}
							{plan.title === "Personal" ? (
								<Download size={17} />
							) : (
								<ArrowUpRight size={17} />
							)}
						</a>
						<ul>
							{plan.features.map((feature) => (
								<li key={feature}>
									<Check size={18} />
									{feature}
								</li>
							))}
						</ul>
					</article>
				))}
			</div>
		</section>
	);
}

export function Landing(page: Props) {
	const [theme, setTheme] = useState<"light" | "dark">("light");
	useEffect(() => {
		try {
			const saved = localStorage.getItem("cap-landing-theme");
			if (saved === "light" || saved === "dark") setTheme(saved);
		} catch {
			return;
		}
	}, []);
	function choose(next: "light" | "dark") {
		setTheme(next);
		try {
			localStorage.setItem("cap-landing-theme", next);
		} catch {
			return;
		}
	}
	return (
		<div className="cap-landing" data-theme={theme}>
			<Header {...page} />
			<div className="wrap">
				<div className="intro">
					<h1>Screen recording with automatic zoom.</h1>
					<div>
						<p>
							Cap is an open source screen recorder for Mac, Windows and Linux.
							It zooms in where you click.
						</p>
						<Downloads page={page} source="home_header" />
					</div>
				</div>
				<Editor onPlay={page.onPlay} />
			</div>
			{page.section?.("studio")}
			<Modes />
			<Share />
			<Storage />
			<Migration {...page} />
			<Proof {...page} />
			{page.section?.("pricing")}
			<Pricing {...page} />
			<section className="wrap questions" id={"faq"}>
				<div>
					<h2>Questions</h2>
					<p>
						Contact <a href="mailto:hello@cap.so">hello@cap.so</a>
					</p>
				</div>
				<div className="answers">
					{page.questions.map(({ question, answer }) => (
						<div key={question}>
							<h3>{question}</h3>
							<p>{answer}</p>
						</div>
					))}
				</div>
			</section>
			{page.section?.("final_cta")}
			<section className="band">
				<div className="wrap row download">
					<h2>Cap for Mac, Windows and Linux</h2>
					<Downloads page={page} source="home_final" />
				</div>
			</section>
			<footer className="wrap">
				<div className="directory">
					<div>
						<Brand />
						<p>Open source screen recording.</p>
					</div>
					{Object.entries(directory).map(([name, links]) => (
						<div key={name}>
							<h3>{name}</h3>
							{Object.entries(links).map(([label, href]) => (
								<a key={label} href={href}>
									{label}
								</a>
							))}
						</div>
					))}
				</div>
				<div className="row legal">
					<span>© {new Date().getFullYear()} Cap Software, Inc.</span>
					{page.moreLinks}
					<div>
						<button
							type="button"
							aria-pressed={theme === "light"}
							onClick={() => choose("light")}
						>
							Light
						</button>{" "}
						/{" "}
						<button
							type="button"
							aria-pressed={theme === "dark"}
							onClick={() => choose("dark")}
						>
							Dark
						</button>
					</div>
				</div>
			</footer>
		</div>
	);
}
