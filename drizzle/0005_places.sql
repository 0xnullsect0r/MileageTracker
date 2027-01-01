CREATE TABLE "places" (
	"id" uuid PRIMARY KEY NOT NULL,
	"name" text NOT NULL,
	"lat" double precision NOT NULL,
	"lng" double precision NOT NULL,
	"radius_m" integer,
	"created_by" uuid,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp with time zone
);
--> statement-breakpoint
ALTER TABLE "entries" ADD COLUMN "start_lat" double precision;--> statement-breakpoint
ALTER TABLE "entries" ADD COLUMN "start_lng" double precision;--> statement-breakpoint
ALTER TABLE "entries" ADD COLUMN "end_lat" double precision;--> statement-breakpoint
ALTER TABLE "entries" ADD COLUMN "end_lng" double precision;--> statement-breakpoint
ALTER TABLE "entries" ADD COLUMN "start_place_id" uuid;--> statement-breakpoint
ALTER TABLE "entries" ADD COLUMN "end_place_id" uuid;--> statement-breakpoint
ALTER TABLE "places" ADD CONSTRAINT "places_created_by_users_id_fk" FOREIGN KEY ("created_by") REFERENCES "public"."users"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "places_updated_idx" ON "places" USING btree ("updated_at");--> statement-breakpoint
ALTER TABLE "entries" ADD CONSTRAINT "entries_start_place_id_places_id_fk" FOREIGN KEY ("start_place_id") REFERENCES "public"."places"("id") ON DELETE set null ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "entries" ADD CONSTRAINT "entries_end_place_id_places_id_fk" FOREIGN KEY ("end_place_id") REFERENCES "public"."places"("id") ON DELETE set null ON UPDATE no action;