import {
	OAUTH_STATE_TTL_SECONDS,
	RELAY_EVENT_RETENTION_SECONDS,
	WORKOUT_LOG_RETENTION_SECONDS,
	nowUtcSeconds,
} from "./types.ts";

export interface CronPurgeResult {
	deletedRelayEvents: number;
	deletedR2Objects: number;
	deletedWorkoutLogs: number;
	deletedDirectActivities?: number;
}

/**
 * Daily cron purge:
 * - Deletes relay_events, garmin_activities, garmin_wellness, and R2 objects older than 30 days
 * - Deletes expired oauth_states (> 10 min)
 * - Deletes workout_push_log and direct_workout_pushes older than 90 days
 */
export async function runDailyPurge(env: Cloudflare.Env, now = nowUtcSeconds()): Promise<CronPurgeResult> {
	const relayCutoff = now - RELAY_EVENT_RETENTION_SECONDS;
	const workoutCutoff = now - WORKOUT_LOG_RETENTION_SECONDS;
	const oauthCutoff = now - OAUTH_STATE_TTL_SECONDS;

	const expiredEvents = await env.DB.prepare(
		`SELECT event_id, r2_object_key FROM relay_events
		 WHERE received_utc < ?
		 LIMIT 200`,
	)
		.bind(relayCutoff)
		.all<{ event_id: string; r2_object_key: string | null }>();

	const rows = expiredEvents.results ?? [];
	const r2Keys = rows.map((r) => r.r2_object_key).filter((k): k is string => Boolean(k));

	const expiredDirectActs = await env.DB.prepare(
		`SELECT summary_id, r2_fit_key FROM garmin_activities
		 WHERE received_at < ?
		 LIMIT 200`,
	)
		.bind(relayCutoff)
		.all<{ summary_id: string; r2_fit_key: string | null }>()
		.catch(() => ({ results: [] as Array<{ summary_id: string; r2_fit_key: string | null }> }));

	const directRows = expiredDirectActs.results ?? [];
	const directR2Keys = directRows.map((r) => r.r2_fit_key).filter((k): k is string => Boolean(k));
	const allR2Keys = [...r2Keys, ...directR2Keys];
	if (allR2Keys.length > 0) {
		await env.FIT_BUCKET.delete(allR2Keys);
	}

	const eventIds = rows.map((r) => r.event_id);
	const directSummaryIds = directRows.map((r) => r.summary_id);
	const statements: D1PreparedStatement[] = [];
	if (eventIds.length > 0) {
		const placeholders = eventIds.map(() => "?").join(",");
		statements.push(
			env.DB.prepare(`DELETE FROM relay_events WHERE event_id IN (${placeholders})`).bind(...eventIds),
		);
	}
	statements.push(
		env.DB.prepare("DELETE FROM workout_push_log WHERE updated_utc < ?").bind(workoutCutoff),
	);

	const batchResults = await env.DB.batch(statements);
	const deletedWorkoutLogs = batchResults[batchResults.length - 1]?.meta.changes ?? 0;

	// Clean up direct relay tables safely (even in test fixtures without direct schema)
	try {
		const directCleanup: D1PreparedStatement[] = [
			env.DB.prepare("DELETE FROM oauth_states WHERE created_at < ?").bind(oauthCutoff),
			env.DB.prepare("DELETE FROM direct_session_tokens WHERE claimed_at IS NULL AND created_at < ?").bind(now - 86400),
			env.DB.prepare("DELETE FROM garmin_wellness WHERE updated_at < ?").bind(relayCutoff),
			env.DB.prepare("DELETE FROM direct_workout_pushes WHERE updated_utc < ?").bind(workoutCutoff),
		];
		if (directSummaryIds.length > 0) {
			const placeholders = directSummaryIds.map(() => "?").join(",");
			directCleanup.push(
				env.DB.prepare(`DELETE FROM garmin_activities WHERE summary_id IN (${placeholders})`).bind(
					...directSummaryIds,
				),
			);
		}
		await env.DB.batch(directCleanup);
	} catch {
		// Direct tables optional in legacy test runs
	}

	return {
		deletedRelayEvents: eventIds.length,
		deletedR2Objects: allR2Keys.length,
		deletedWorkoutLogs,
		deletedDirectActivities: directSummaryIds.length,
	};
}
