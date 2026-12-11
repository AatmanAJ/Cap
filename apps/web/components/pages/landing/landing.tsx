import { ArrowUpRight, Download, Menu } from "lucide-react";
import { type ReactNode, useEffect, useRef, useState } from "react";
import { PRICING } from "../../../data/pricing";
import { isLoomShareUrl } from "../../../lib/loom-import-href";
import { Editor, Modes, Share } from "./recording";
import "./landing.css";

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

function Pricing({ onPricing, download, onDownload }: Props) {
	const { commercial, pro } = PRICING;
	return (
		<section className="wrap pricing" id={"pricing"}>
			<h2>How much does Cap cost?</h2>
			<div>
				<div>
					<h3>Personal</h3>
					<p>Record and edit on your own computer.</p>
				</div>
				<div>
					Free<p>For personal use</p>
				</div>
				<a href={download} onClick={() => onDownload("home_pricing")}>
					Download Cap
				</a>
			</div>
			<div>
				<div>
					<h3>Commercial licence</h3>
					<p>Use the desktop app for work.</p>
				</div>
				<div>
					${commercial.yearly} a year
					<p>${commercial.lifetime} for a lifetime licence</p>
				</div>
				<a href="/pricing">Get a licence</a>
			</div>
			<div>
				<div>
					<h3>Cap Pro</h3>
					<p>Share without the free plan’s limits.</p>
				</div>
				<div>
					${pro.annualPerMonth} a month
					<p>
						${pro.yearlyTotal} billed annually, or ${pro.monthly} monthly
					</p>
				</div>
				<a className="primary" href="/pricing" onClick={onPricing}>
					Get Cap Pro
				</a>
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
