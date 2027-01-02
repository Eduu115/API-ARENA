import { useTranslation } from "react-i18next";
import Topbar from "../../components/Topbar";
import BottomNav from "../../components/BottomNav";
import CustomCursor from "../../components/CustomCursor";
import SeoBreadcrumb from "../../components/SeoBreadcrumb";
import { GubiaLogo } from "../../components/GubiaCredit";
import { usePageMeta } from "../../lib/usePageMeta";
import { aboutGraph } from "../../seo/site";
import { useAppLocale } from "../../routes/LocaleLayout";
import "../challenges/challenges.css";
import "./about.css";

export default function AboutPage() {
  const { t } = useTranslation("about");
  const { locale } = useAppLocale();
  const stack = t("stack.items", { returnObjects: true });
  const timeline = t("timeline.items", { returnObjects: true });
  const links = t("links.items", { returnObjects: true });
  const description = t("meta.description");

  usePageMeta({
    title: t("meta.title"),
    description,
    path: "/about",
    jsonLd: aboutGraph(locale, {
      homeName: t("breadcrumb.home"),
      aboutName: t("meta.title"),
      description,
      personName: t("name"),
      jobTitle: t("role"),
      companyDescription: t("company.body"),
      sameAs: links.map((link) => link.href),
    }),
  });

  return (
    <div className="challenges-page about-page">
      <CustomCursor />
      <div className="ch-grid-bg" aria-hidden="true" />
      <div className="ch-layout" style={{ gridTemplateColumns: "1fr" }}>
        <Topbar onMenuToggle={() => {}} sidebarOpen={false} showSidebarToggle={false} />
        <main className="ch-main">
          <SeoBreadcrumb
            label={t("breadcrumb.aria")}
            items={[
              { name: t("breadcrumb.home"), to: "/" },
              { name: t("breadcrumb.about") },
            ]}
          />

          <header className="ch-page-header">
            <div>
              <div className="ch-page-eyebrow">{t("eyebrow")}</div>
              <h1 className="ch-page-title">
                {t("titleBefore")}
                <em>{t("titleEm")}</em>
              </h1>
              <p className="about-lede">{t("lede")}</p>
            </div>
          </header>

          <div className="about-identity">
            <img className="about-portrait" src="/images/eduardo-serrano.webp" alt={t("portrait")} width="160" height="200" />
            <dl>
              <dt>{t("nameLabel")}</dt>
              <dd>{t("name")}</dd>
              <dt>{t("roleLabel")}</dt>
              <dd>{t("role")}</dd>
            </dl>
          </div>

          <section className="about-section">
            <h2>{t("story.heading")}</h2>
            <p className="about-prose">{t("story.body")}</p>
          </section>

          <section className="about-section">
            <h2>{t("motivation.heading")}</h2>
            <p className="about-prose">{t("motivation.body")}</p>
          </section>

          <section className="about-section">
            <h2>{t("background.heading")}</h2>
            <p className="about-prose">{t("background.body")}</p>
          </section>

          <section className="about-section">
            <h2>{t("stack.heading")}</h2>
            <ul className="about-stack">
              {stack.map((item, index) => (
                <li key={index}>{item}</li>
              ))}
            </ul>
          </section>

          <section className="about-section">
            <h2>{t("timeline.heading")}</h2>
            <ol className="about-timeline">
              {timeline.map((item, index) => (
                <li key={index}>
                  <time>{item.when}</time>
                  <span>{item.what}</span>
                </li>
              ))}
            </ol>
          </section>

          <section className="about-section">
            <h2>{t("links.heading")}</h2>
            <dl className="about-links">
              {links.map((item, index) => (
                <div key={index}>
                  <dt>{item.label}</dt>
                  <dd>
                    <a href={item.href} target="_blank" rel="noopener noreferrer">
                      {item.href.replace(/^https:\/\/(www\.)?|\/$/g, "")}
                    </a>
                  </dd>
                </div>
              ))}
            </dl>
          </section>

          <section className="about-section">
            <h2>{t("contact.heading")}</h2>
            <p className="about-prose">{t("contact.body")}</p>
          </section>

          <section className="about-section about-company">
            <h2>{t("company.heading")}</h2>
            <p className="about-prose">{t("company.body")}</p>
            <GubiaLogo />
          </section>
        </main>
      </div>
      <BottomNav />
    </div>
  );
}
