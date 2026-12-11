import {
	Captions,
	Clapperboard,
	Link,
	Link2,
	Maximize,
	Pause,
	Play,
	RotateCcw,
	Scissors,
	Search,
	SkipBack,
	SkipForward,
	SlidersHorizontal,
} from "lucide-react";
import { useEffect, useId, useRef, useState } from "react";

import { Artwork, duration, Filmstrip, zooms } from "./bloom";
import { useExample } from "./examples";

const timecode = (time: number) =>
	`0:${String(Math.floor(time + 0.000001)).padStart(2, "0")}`;
const replyHold = 2.65;
const replyTime = 8;

function usePlayer(scene: "editor" | "viewer") {
	const surface = useRef<HTMLDivElement>(null);
	const [visible, setVisible] = useState(false);
	const [compact, setCompact] = useState(false);
	const started = useRef(false);
	const [position, setPosition] = useState(scene === "editor" ? 4 : replyTime);
	const time = position < 0 ? replyTime : position;
	const connection = position < 0 ? position + replyHold : null;
	const [playing, setPlaying] = useState(false);
	const [speed, setSpeed] = useState(1);
	const [reduced, setReduced] = useState(false);
	const [foreground, setForeground] = useState(true);
	useEffect(() => {
		const media = matchMedia("(prefers-reduced-motion: reduce)");
		const node = surface.current;
		if (!node) return;
		const update = () => {
			setReduced(media.matches);
			if (media.matches) {
				setPlaying(false);
				setPosition((current) => (current < 0 ? replyTime : current));
				started.current = true;
			}
		};
		update();
		const visibility = () => setForeground(!document.hidden);
		visibility();
		document.addEventListener("visibilitychange", visibility);
		const size = new ResizeObserver(([entry]) => {
			if (entry) setCompact(entry.contentRect.width < 680);
		});
		const trigger =
			scene === "editor" ? node : (node.closest(".share") ?? node);
		const threshold = scene === "editor" ? 0.18 : 0.65;
		const observer = new IntersectionObserver(
			(entries) => {
				for (const entry of entries) {
					if (entry.target === node) setVisible(entry.isIntersecting);
					if (
						entry.target !== trigger ||
						started.current ||
						entry.intersectionRatio < threshold
					)
						continue;
					started.current = true;
					setPosition(scene === "editor" ? 0 : -replyHold);
					setPlaying(true);
				}
			},
			{ threshold: [0, threshold] },
		);
		observer.observe(node);
		if (trigger !== node) observer.observe(trigger);
		size.observe(node);
		media.addEventListener("change", update);
		return () => {
			observer.disconnect();
			size.disconnect();
			document.removeEventListener("visibilitychange", visibility);
			media.removeEventListener("change", update);
		};
	}, [scene]);
	useEffect(() => {
		if (!playing || !visible || !foreground) return;
		let last = performance.now();
		let frame = requestAnimationFrame(tick);
		function tick(now: number) {
			const elapsed = Math.max(0, now - last) / 1000;
			last = now;
			setPosition((current) => {
				const next = current + elapsed * (current < 0 ? 1 : speed);
				return Math.min(
					duration,
					current < 0 && next >= 0 ? replyTime + next : next,
				);
			});
			frame = requestAnimationFrame(tick);
		}
		return () => cancelAnimationFrame(frame);
	}, [playing, speed, visible, foreground]);
	useEffect(() => {
		if (time === duration) setPlaying(false);
	}, [time]);

	function seek(seconds: number) {
		started.current = true;
		setPlaying(false);
		setPosition(seconds);
	}
	function toggle() {
		started.current = true;
		if (time === duration) setPosition(0);
		setPlaying(!playing);
	}
	function replayReply() {
		started.current = true;
		setPosition(reduced ? replyTime : -replyHold);
		setPlaying(!reduced);
	}
	return {
		time,
		connection,
		replayReply,
		playing,
		speed,
		setSpeed,
		reduced,
		seek,
		toggle,
		surface,
		compact,
	};
}

type Player = ReturnType<typeof usePlayer>;

function PlayButton({
	player,
	onPlay,
}: {
	player: Player;
	onPlay?: () => void;
}) {
	const Icon = player.playing
		? Pause
		: player.time === duration
			? RotateCcw
			: Play;
	return (
		<button
			type="button"
			className="play"
			aria-label={player.playing ? "Pause recording" : "Play recording"}
			onClick={() => {
				if (!player.playing) onPlay?.();
				player.toggle();
			}}
		>
			<Icon
				size={16}
				fill={player.time === duration ? "none" : "currentColor"}
			/>
		</button>
	);
}

function Scrubber({ player }: { player: Player }) {
	const [hover, setHover] = useState<number>();
	return (
		<>
			{hover !== undefined && (
				<div
					aria-hidden="true"
					className="seek-tip"
					style={{ left: `${hover * 100}%` }}
				>
					{timecode(hover * duration)}
				</div>
			)}
			<input
				className="scrubber"
				type="range"
				aria-label="Recording position"
				min={0}
				max={duration}
				step={0.1}
				value={player.time}
				aria-valuetext={timecode(player.time)}
				onPointerMove={(event) => {
					if (event.pointerType !== "mouse") return;
					const { left, width } = event.currentTarget.getBoundingClientRect();
					setHover(Math.max(0, Math.min(1, (event.clientX - left) / width)));
				}}
				onPointerLeave={() => setHover(undefined)}
				onChange={(event) => player.seek(event.currentTarget.valueAsNumber)}
			/>
		</>
	);
}

export function Editor({ onPlay }: { onPlay: () => void }) {
	const player = usePlayer("editor");
	const [captions, setCaptions] = useState(false);
	const [split, setSplit] = useState<number | null>(null);
	const [scale, setScale] = useState(1);
	const position = `${(player.time / duration) * 100}%`;
	const edits =
		split === null
			? [0, 4, 8, duration]
			: [0, 4, 8, duration, split].sort((a, b) => a - b);
	return (
		<section className="editor" aria-label="Bloom editing demo">
			<div className="preview" ref={player.surface}>
				<Artwork
					time={player.time}
					format={player.compact ? "phone" : "desktop"}
					reduced={player.reduced}
					crop={scale}
				/>
				{captions && (
					<span className="caption">
						{player.time < 6
							? "Move the type clear of the petals."
							: "Shift the B to the right."}
					</span>
				)}
			</div>
			<div className="transport">
				<span>
					{timecode(player.time)} <span className="muted">/ 0:12</span>
				</span>
				<div>
					<button
						type="button"
						aria-label="Previous edit"
						onClick={() =>
							player.seek(edits.findLast((at) => at < player.time) ?? 0)
						}
					>
						<SkipBack size={16} fill="currentColor" />
					</button>
					<PlayButton player={player} onPlay={onPlay} />
					<button
						type="button"
						aria-label="Next edit"
						onClick={() =>
							player.seek(edits.find((at) => at > player.time) ?? duration)
						}
					>
						<SkipForward size={16} fill="currentColor" />
					</button>
				</div>
				<div className="tools">
					<button
						type="button"
						disabled={
							split === null && (player.time === 0 || player.time === duration)
						}
						onClick={() => setSplit(split === null ? player.time : null)}
					>
						{split === null ? "Split" : "Join"}
					</button>
					<input
						type="range"
						min={1}
						max={1.6}
						step={0.01}
						value={scale}
						aria-label="Preview magnification"
						onChange={(event) => setScale(event.currentTarget.valueAsNumber)}
					/>
					<button
						type="button"
						aria-label="Enlarge preview"
						disabled={scale >= 1.6}
						onClick={() => setScale(Math.min(1.6, scale + 0.1))}
					>
						+
					</button>
				</div>
			</div>
			<div className="timeline">
				<div className="tracks">
					<button
						type="button"
						aria-label="Captions"
						aria-pressed={captions}
						onClick={() => setCaptions(!captions)}
					>
						<Captions size={15} /> Captions
					</button>
					<span>
						<Clapperboard size={26} /> Video
					</span>
					<span>
						<Search size={26} /> Zoom
					</span>
				</div>
				<div className="sequence">
					<div className="ticks">
						{Array.from({ length: duration + 1 }, (_, i) => (
							<span key={timecode(i)}>{timecode(i)}</span>
						))}
					</div>
					<div className="clip">
						<Filmstrip />
						{split !== null && (
							<i style={{ left: `${(split / duration) * 100}%` }} />
						)}
					</div>
					<div className="zooms">
						{zooms.map(({ start, end, factor }) => (
							<span
								key={start}
								data-active={player.time >= start && player.time < end}
								style={{
									left: `${(100 * start) / duration}%`,
									width: `${(100 * (end - start)) / duration}%`,
								}}
							>
								<Search size={14} />
								<span>Automatic Zoom</span>
								{factor}×
							</span>
						))}
					</div>
					<div className="needle" style={{ left: position }} />
					<Scrubber player={player} />
				</div>
			</div>
		</section>
	);
}

export function Modes() {
	const [studio, setStudio] = useState<boolean>();
	const example = useExample();
	const entered = example["data-entered"];
	useEffect(() => {
		if (
			!entered ||
			studio !== undefined ||
			matchMedia("(prefers-reduced-motion: reduce)").matches
		)
			return;
		const timer = window.setTimeout(() => setStudio(true), 2150);
		return () => window.clearTimeout(timer);
	}, [entered, studio]);
	return (
		<section className="wrap modes" id={"modes"}>
			<h2>Send it now, or take another pass.</h2>
			<div className="mode-choice">
				<div>
					<button
						type="button"
						id={"instant"}
						onFocus={() => setStudio((current) => current ?? false)}
						aria-pressed={!studio}
						onClick={() => setStudio(false)}
					>
						<Link2 />
						<span>
							<strong>Instant Mode</strong>When you stop recording, the link is
							already on your clipboard.
						</span>
					</button>
					<button
						type="button"
						id={"studio"}
						onFocus={() => setStudio((current) => current ?? false)}
						aria-pressed={!!studio}
						onClick={() => setStudio(true)}
					>
						<SlidersHorizontal />
						<span>
							<strong>Studio Mode</strong>Keep the full recording on your
							computer. Trim a pause, adjust the zoom and add captions.
						</span>
					</button>
				</div>
				<div
					className="comparison"
					{...example}
					data-edited={!!studio}
					aria-hidden="true"
				>
					<div className="mode-result">
						<div className="mode-toolbar">
							{studio ? <Scissors size={16} /> : <Link size={16} />}
							{studio ? "Bloom.cap" : "Bloom"}
							<span>0:12</span>
						</div>
						<div className="mode-window">
							<Artwork time={4} format="modes" reduced />
							{studio && (
								<span className="caption">
									Move the type clear of the petals.
								</span>
							)}
						</div>
						<div className="mode-track">
							{studio ? (
								<>
									<Filmstrip />
									<i />
								</>
							) : (
								<>
									<Link2 size={18} />
									Instant share link
								</>
							)}
						</div>
					</div>
				</div>
			</div>
		</section>
	);
}

const tabs = ["Comments", "Summary", "Transcript"] as const;
const comments = [
	{ author: "Mia", message: "Could the B sit clear of the petals?" },
	{ author: "Jon", message: "Yes. I’ll move the type to the right." },
];
const transcript = [
	{ at: 0, line: "Here’s the Bloom layout." },
	{ at: 4, line: "Move the type clear of the petals." },
	{ at: 8, line: "On blue, the B overlaps. I’ll move it to the right." },
];

function Signal({ elapsed }: { elapsed: number }) {
	const marker = useRef<HTMLSpanElement>(null);
	const [delta, setDelta] = useState({ x: 0, y: 0 });
	useEffect(() => {
		const node = marker.current;
		const track = node?.closest(".share")?.querySelector(".progress");
		const target = node?.parentElement;
		if (!node || !track || !target) return;
		const measure = () => {
			const origin = track.getBoundingClientRect();
			const end = target.getBoundingClientRect();
			setDelta({
				x:
					origin.left +
					(origin.width * replyTime) / duration -
					end.left -
					end.width / 2,
				y: origin.top + origin.height / 2 - end.top - end.height / 2,
			});
		};
		const resize = new ResizeObserver(measure);
		resize.observe(track);
		resize.observe(target);
		measure();
		return () => resize.disconnect();
	}, []);
	const p = Math.min(1, Math.max(0, (elapsed - 0.22) / 0.85));
	const blend = p * p * (3 - 2 * p);
	return (
		<span
			aria-hidden="true"
			className="signal"
			ref={marker}
			style={{
				opacity: Math.max(0, Math.min(1, elapsed * 7, (1.3 - elapsed) * 6)),
				transform: `translate(${delta.x * (1 - blend)}px,${delta.y * (1 - blend) - Math.sin(Math.PI * blend) * 56}px) scale(${1 + 0.2 * Math.sin(Math.PI * blend)})`,
			}}
		>
			0:08
		</span>
	);
}

export function Share() {
	const player = usePlayer("viewer");
	const [annotation, setAnnotation] = useState<string>();
	const [active, setActive] = useState(0);
	const id = useId();
	const viewer = player.surface;
	const [fullscreen, setFullscreen] = useState(false);
	useEffect(() => setFullscreen(document.fullscreenEnabled), []);
	function jump(at: number, author?: string) {
		player.seek(at);
		setAnnotation(author);
	}
	const cue = player.connection;
	const marked =
		cue === null
			? (annotation ?? (player.reduced ? "Mia" : undefined))
			: cue >= 1
				? "Mia"
				: undefined;
	function chooseTab(index: number) {
		if (cue !== null || !player.playing) jump(player.time);
		setActive(index);
	}
	return (
		<section className="feedback" id={"share"}>
			<div className="wrap">
				<div className="row">
					<h2>“Right here.”</h2>
					<p>
						Even hours later, a comment takes you back to the exact frame they
						meant.
					</p>
				</div>
				<div className="share">
					<div className="viewer" ref={viewer}>
						<Artwork
							time={player.time}
							format="viewer"
							reduced={player.reduced}
							annotated={!!marked}
						/>
						<div className="controls">
							<div
								className="progress"
								data-linked={
									cue !== null || (!!marked && player.time === replyTime)
								}
							>
								<span style={{ width: `${(player.time / duration) * 100}%` }} />
								<Scrubber player={player} />
							</div>
							<PlayButton player={player} />
							<span>{timecode(player.time)} / 0:12</span>
							<button
								className="speed"
								type="button"
								aria-label={`Playback speed ${player.speed}×`}
								onClick={() =>
									player.setSpeed(player.speed === 2 ? 0.5 : player.speed + 0.5)
								}
							>
								{player.speed}×
							</button>
							{fullscreen && (
								<button
									type="button"
									aria-label="Toggle fullscreen"
									onClick={async () => {
										try {
											if (document.fullscreenElement)
												await document.exitFullscreen();
											else await viewer.current?.requestFullscreen();
										} catch {
											setFullscreen(false);
										}
									}}
								>
									<Maximize size={20} />
								</button>
							)}
						</div>
					</div>
					<div className="discussion">
						<div className="tabs" role="tablist" aria-label="Example recording">
							{tabs.map((tab, i) => (
								<button
									key={tab}
									type="button"
									id={`${id}-${tab}`}
									role="tab"
									tabIndex={i === active ? 0 : -1}
									aria-selected={i === active}
									aria-controls={id}
									onClick={() => chooseTab(i)}
									onKeyDown={(event) => {
										const next = {
											ArrowRight: (i + 1) % 3,
											ArrowLeft: (i + 2) % 3,
											Home: 0,
											End: 2,
										}[event.key];
										if (next === undefined) return;
										event.preventDefault();
										chooseTab(next);
										document.getElementById(`${id}-${tabs[next]}`)?.focus();
									}}
								>
									{tab}
								</button>
							))}
						</div>
						<div
							className="panel"
							id={id}
							role="tabpanel"
							aria-labelledby={`${id}-${tabs[active]}`}
						>
							{tabs[active] === "Comments" ? (
								comments.map(({ author, message }) => (
									<button
										key={author}
										className="comment"
										type="button"
										aria-current={
											marked === author && player.time === replyTime
										}
										onClick={() => jump(replyTime, author)}
									>
										<span>{author[0]}</span>
										<span>
											<strong>
												{author}
												<span
													className="timestamp"
													data-incoming={
														author === "Mia" && cue !== null && cue < 1
													}
												>
													0:08
													{author === "Mia" && cue !== null && (
														<Signal elapsed={cue} />
													)}
												</span>
											</strong>
											{message}
										</span>
									</button>
								))
							) : tabs[active] === "Summary" ? (
								<p>
									The word and petals overlap. Jon separates them on white, then
									shifts the word right on blue to give the B more room.
								</p>
							) : (
								transcript.map(({ at, line }) => (
									<button
										key={at}
										className="line"
										type="button"
										onClick={() => jump(at)}
									>
										<strong>{timecode(at)}</strong>
										{line}
									</button>
								))
							)}
						</div>
						<button
							type="button"
							className="replay"
							onClick={() => {
								setActive(0);
								setAnnotation("Mia");
								player.replayReply();
							}}
						>
							<RotateCcw size={17} />
							{player.reduced ? "Show the mark" : "Replay the reply"}
						</button>
					</div>
				</div>
			</div>
		</section>
	);
}
